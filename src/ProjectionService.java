package cn.filmflow.lab;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.graphics.*;
import android.hardware.display.*;
import android.media.projection.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.util.concurrent.*;

public final class ProjectionService extends Service implements Choreographer.VsyncCallback,TextureView.SurfaceTextureListener {
    final Handler main=new Handler(Looper.getMainLooper());
    WindowManager windows;
    MediaProjection projection;
    VirtualDisplay display;
    FrameLayout root;
    TextureView screen;
    volatile FrameGuard.Badge badgeProbe;
    FloatingHud hud;
    VideoOutput video;
    SurfaceTexture input;
    Surface surface;
    WindowManager.LayoutParams layer;
    int width,height,limit,sequence,sharedWidth,sharedHeight;
    volatile boolean active,closed;
    static int sharing;
    static String liveEngine="",liveSize="";
    boolean visible=true,armed;
    final ScheduledExecutorService sampler=Executors.newSingleThreadScheduledExecutor();
    volatile HudMetrics.Hardware deviceStats=HudMetrics.EMPTY;
    long maxGap;
    long lastUpdate;
    final FramePacer.RefreshRetry refreshRetry=new FramePacer.RefreshRetry();
    private int retryMode;
    final FramePacer pacer=new FramePacer();
    boolean sync;
    int target,multiplier;
    volatile int flowPercent=100;
    volatile boolean useLsfg,lsfg4;
    volatile boolean asyncLsfg;
    volatile int lsfgPercent,lsfgMultiplier;
    float hz;
    int updates;
    final Runnable timeout=()->{
        if(!closed && active && !armed){
            String state=video==null?"no_texture":video.diagnostic;
            pause("startup_timeout "+state,"未检测到有效视频");
            toast("未检测到动态画面，请确认播放中且仅共享播放器。可在主界面导出日志。");
        }
    };
    @Override public IBinder onBind(Intent i){return null;}
    void toast(String s){Toast.makeText(this,s,Toast.LENGTH_LONG).show();}
    @Override public int onStartCommand(Intent intent,int flags,int id){
        if(intent==null || "stop".equals(intent.getAction())){stopSelf();return START_NOT_STICKY;}
        if(projection!=null)return START_NOT_STICKY;
        SessionLog.init(getFilesDir());
        try{
            String channel="projection";
            getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(channel,"视频插帧",NotificationManager.IMPORTANCE_LOW));
            PendingIntent stop=PendingIntent.getService(this,0,new Intent(this,getClass()).setAction("stop"),PendingIntent.FLAG_IMMUTABLE);
            Notification n=new Notification.Builder(this,channel).setSmallIcon(R.drawable.ic_film)
                .setContentTitle("韩添帧 · 正在共享画面").setContentText("点此停止共享并关闭悬浮窗")
                .setOngoing(true).setContentIntent(stop).build();
            startForeground(1,n,ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
            limit=intent.getIntExtra("height",720);
            Display device=getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
            Context overlay=createWindowContext(device,WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,null);
            windows=overlay.getSystemService(WindowManager.class);
            SessionLog.event("SESSION v0.16.0 sdk="+Build.VERSION.SDK_INT+" soc="+Build.SOC_MODEL+
                " refresh="+device.getRefreshRate()+" limit="+limit+" output=TextureView");
            projection=getSystemService(MediaProjectionManager.class).getMediaProjection(Activity.RESULT_OK,intent.getParcelableExtra("grant",Intent.class));
            projection.registerCallback(new MediaProjection.Callback(){
                @Override public void onStop(){SessionLog.event("projection stopped by system");stopSelf();}
                @Override public void onCapturedContentResize(int w,int h){if(!closed)resize(w,h);}
                @Override public void onCapturedContentVisibilityChanged(boolean shown){
                    visible=shown;
                    SessionLog.event("source_visible="+shown+" armed="+armed);
                    if(!closed && !visible && active)pause("source_hidden","播放器不可见");
                }
            },main);
            Rect bounds=windows.getMaximumWindowMetrics().getBounds();resize(bounds.width(),bounds.height());
            addControls(overlay);
            DeviceStats stats=new DeviceStats(getApplicationContext());
            sampler.scheduleWithFixedDelay(()->{
                if(!active || closed || !hud.monitoring()){
                    deviceStats=HudMetrics.EMPTY;
                    return;
                }
                try{deviceStats=stats.sample();}
                catch(RuntimeException ex){SessionLog.error("device_stats",ex);deviceStats=HudMetrics.EMPTY;}
            },0,2,TimeUnit.SECONDS);
        }catch(RuntimeException ex){fail("无法开始单应用共享，请重新授权",ex);}
        return START_NOT_STICKY;
    }
    void resize(int w,int h){
        if(w<=0||h<=0)return;
        CaptureSize capture=new CaptureSize(w,h,limit);
        int x=capture.width,y=capture.height;
        if(armed && sharedWidth>sharedHeight && w<h)leaveVideo("leave_landscape");
        sharedWidth=w;sharedHeight=h;
        if(hud!=null)hud.captureSize(w,h,x,y);
        SessionLog.event("source="+w+"x"+h+" capture="+x+"x"+y);
        if(x==width && y==height)return;
        width=x;height=y;liveSize=x+"×"+y;
        if(input!=null){
            try{
                input.setDefaultBufferSize(x,y);
                if(display!=null)display.resize(x,y,getResources().getDisplayMetrics().densityDpi);
                if(active)prime();
            }catch(RuntimeException ex){fail("画面尺寸变化，请重试",ex);}
        }
    }
    private android.window.OnBackInvokedDispatcher backDispatcher;
    private final android.window.OnBackInvokedCallback back=()->leaveVideo("system_back");
    private void leaveVideo(String reason){
        if(active && armed && !closed)pause(reason,null);
    }
    private void backEnabled(boolean enabled){
        if(!enabled){
            layer.flags|=WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            if(backDispatcher!=null)backDispatcher.unregisterOnBackInvokedCallback(back);
            backDispatcher=null;
            return;
        }
        // The overlay receives Back only while showing interpolated frames.
        layer.flags&=~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        layer.flags|=WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL|WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM;
        backDispatcher=root.findOnBackInvokedDispatcher();
        if(backDispatcher!=null)backDispatcher.registerOnBackInvokedCallback(
            android.window.OnBackInvokedDispatcher.PRIORITY_OVERLAY,back);
    }
    void addControls(Context ctx){
        root=new FrameLayout(ctx);
        layer=new WindowManager.LayoutParams(-1,-1,WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE|WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE|
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN|WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT);
        layer.alpha=0;
        layer.setFitInsetsTypes(0);
        layer.layoutInDisplayCutoutMode=WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        screen=new TextureView(ctx);screen.setOpaque(false);screen.setSurfaceTextureListener(this);
        // Playback is modal. Dismiss only via explicit controls, never a stray tap.
        screen.setClickable(true);
        screen.setOnTouchListener(new View.OnTouchListener(){
            float x,y;int edge;
            final float density=ctx.getResources().getDisplayMetrics().density;
            public boolean onTouch(View v,MotionEvent event){
                if(!armed || !active)return false;
                int action=event.getActionMasked();
                if(action==MotionEvent.ACTION_DOWN){
                    x=event.getX();y=event.getY();
                    edge=x<=32*density?1:x>=v.getWidth()-32*density?-1:0;
                }else if(action==MotionEvent.ACTION_POINTER_DOWN){
                    edge=0;
                    if(event.getPointerCount()>=3)leaveVideo("three_fingers");
                }else if(edge!=0){
                    float inward=edge*(event.getX()-x);
                    if(action==MotionEvent.ACTION_CANCEL ||
                       (inward>=48*density && inward>Math.abs(event.getY()-y)*1.5f)){
                        edge=0;leaveVideo("edge_back");
                    }
                }
                return true;
            }
        });
        root.addView(screen,-1,-1);
        windows.addView(root,layer);
        hud=new FloatingHud(ctx,windows,this::begin,()->pause("controls",null),this::restart,this::stopSelf,this::openApp,this::changeSync);
        hud.captureSize(sharedWidth,sharedHeight,width,height);
        hud.show();sharing=1;
    }
    void openApp(){
        if(active)pause("open_app",null);
        try{startActivity(new Intent(this,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TOP));}
        catch(RuntimeException e){SessionLog.error("open_app",e);toast("请打开韩添帧导出日志");}
    }
    @Override public void onConfigurationChanged(Configuration config){
        super.onConfigurationChanged(config);
        if(hud!=null&&!closed)hud.reposition();
    }
    void begin(){
        if(closed || active)return;
        if(!visible){toast("请先切换到共享的播放器");return;}
        active=true;
        prime();
        try{if(display!=null)display.setSurface(surface);}
        catch(RuntimeException ex){fail("共享已失效，请重新开始",ex);return;}
        Choreographer.getInstance().postVsyncCallback(this);
    }
    void restart(){
        if(closed || !active || !visible)return;
        // Keep the projection and the one display callback. prime() advances
        // the session token and re-checks the new configuration on FilmEGL.
        SessionLog.event("RESTART from="+sequence);
        prime();
    }
    void changeSync(){
        if(!active)return;
        SharedPreferences prefs=getSharedPreferences("floating_hud",0);
        sync=prefs.getBoolean("vsync",true);target=useLsfg?0:prefs.getInt("fps",0);
        multiplier=useLsfg?lsfgMultiplier:prefs.getInt("multiplier",2);
        int scale=prefs.getInt("flowPercent",100);
        flowPercent=scale==50 || scale==75 ? scale : 100;
        Display d=root.getDisplay();
        hz=d.getRefreshRate();
        Display.Mode current=d.getMode();
        Display.Mode[] modes=d.getSupportedModes();
        float[] rates=new float[modes.length];
        int activeMode=-1;
        for(int i=0;i<modes.length;i++){
            Display.Mode m=modes[i];
            if(m.getModeId()==current.getModeId())activeMode=i;
            if(m.getPhysicalHeight()==current.getPhysicalHeight() && m.getPhysicalWidth()==current.getPhysicalWidth())
                rates[i]=m.getRefreshRate();
        }
        float vote=sync?FramePacer.playbackRate(rates,hz,multiplier,target):0;
        if(sync && useLsfg && lsfg4 && multiplier==2 && target==0)
            vote=FramePacer.movieDoubleRate(rates,hz);
        int selected=useLsfg?FramePacer.modeIndex(rates,activeMode,vote):-1;
        refreshRetry.reset();
        int fallback=FramePacer.modeIndex(rates,activeMode,120f);
        retryMode=sync && useLsfg && lsfg4 && multiplier==2 && vote>121 && fallback>=0
            ?modes[fallback].getModeId():0;
        layer.preferredDisplayModeId=selected<0?0:modes[selected].getModeId();
        layer.preferredRefreshRate=selected<0?vote:0;
        voteView(useLsfg?vote:0);
        windows.updateViewLayout(root,layer);
        pacer.reset();
        SessionLog.event("vsync="+sync+" target="+target+" multiplier="+multiplier+" displayHz="+hz+" preferredHz="+vote+" modeId="+layer.preferredDisplayModeId+
            " modes="+java.util.Arrays.toString(rates));
    }
    private void voteView(float rate){
        if(Build.VERSION.SDK_INT>=35)try{
            screen.setRequestedFrameRate(rate>0?rate:View.REQUESTED_FRAME_RATE_CATEGORY_DEFAULT);
        }catch(RuntimeException ex){SessionLog.error("view_rate",ex);}
    }
    void prime(){
        main.removeCallbacks(timeout);
        backEnabled(false);
        sharing=2;liveEngine="";
        armed=false;updates=0;sequence++;lastUpdate=maxGap=0;
        hud.preparing();
        useLsfg=LsfgSettings.enabled(this);
        lsfg4=LsfgSettings.four(this);
        asyncLsfg=getSharedPreferences("lsfg",MODE_PRIVATE).getBoolean("async",true);
        lsfgPercent=LsfgSettings.flowPercent(this);
        lsfgMultiplier=LsfgSettings.multiplier(this);
        if(!useLsfg)hud.engine("独立算法");
        // Keep the TextureView compositing during the probe, without covering the player.
        layer.alpha=.78f;layer.flags|=WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        screen.setAlpha(.01f);
        badgeProbe=null;
        int attempt=sequence;
        main.postDelayed(()->{
            if(!closed&&active&&!armed&&attempt==sequence)badgeProbe=hud.template();
        },80);
        changeSync();
        SessionLog.event("START attempt="+sequence+" probe=badge captureConnected="+(surface!=null));
        if(video!=null)video.start(sequence,width,height);
        main.postDelayed(timeout,lsfg4?45000:useLsfg?(lsfgMultiplier>2?30000:20000):8500);
    }
    void engineResult(int token,boolean ok,boolean split,boolean four){
        if(closed||!active||sequence!=token)return;
        liveEngine=ok?(four?"LSFG 4.0":"LSFG 3.1"):"独立算法";
        if(lsfg4)getSharedPreferences("lsfg",0).edit().putString("last40",four?"自检通过":"启动失败，已回退").apply();
        if(ok){
            hud.ready();
            if(lsfg4&&!four)toast("4.0 自检未通过，本次使用 3.1。请检查正版 DLL 版本并导出日志。");
            hud.engine((four?"LSFG 4.0 · ":lsfg4?"LSFG 3.1 回退 · ":"LSFG 3.1 · ")+(split?"异步":"串行")+" · "+lsfgMultiplier+"× · "+lsfgPercent+"%");
        }else{
            useLsfg=false;
            changeSync();
            hud.engine("独立算法（LSFG 回退）");
            toast("LSFG 运行异常，本次改用独立算法。可导出日志查看。");
        }
    }
    void pause(String reason,String message){
        if(!active||closed)return;
        SessionLog.event("RETURN reason="+reason+" armed="+armed+" textureUpdates="+updates);
        boolean armedBeforePause=armed;
        active=false;armed=false;sequence++;
        if(video!=null)video.cancel("controls".equals(reason) && useLsfg && asyncLsfg && armedBeforePause);
        main.removeCallbacks(timeout);
        Choreographer.getInstance().removeVsyncCallback(this);
        badgeProbe=null;screen.setAlpha(.01f);
        layer.preferredRefreshRate=0;layer.preferredDisplayModeId=0;voteView(0);
        backEnabled(false);
        layer.alpha=0;layer.flags|=WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        windows.updateViewLayout(root,layer);
        try{if(display!=null)display.setSurface(null);}
        catch(RuntimeException ex){SessionLog.error("detach",ex);stopSelf();}
        sharing=1;liveEngine="";hud.idle(message);
    }
    void issue(int token,String code){
        if(closed||!active||sequence!=token)return;
        if(code.equals("feedback")){
            pause(code,"请改为单应用共享");
            toast("检测到悬浮窗被录入。请重新授权，选择「单个应用」和播放器。");
            openApp();stopSelf();
        }else if(code.equals("black_output")){
            pause(code,"输出异常 · 已回原片");
        }else pause(code,"画面中断 · 已回原片");
    }
    @Override public void onVsync(Choreographer.FrameData frame){
        if(!active||closed)return;
        if(armed && SystemClock.uptimeMillis()-lastUpdate>9500){
            issue(sequence,"texture_stalled");return;
        }
        float actual=root.getDisplay().getRefreshRate();
        if(Math.abs(hz-actual)>.3f){hz=actual;SessionLog.event("displayHz="+hz);}
        int cap=target==0 && multiplier!=0?144:target;
        if(sync && useLsfg && lsfg4 && multiplier==2 && target==0 && hz>144)
            cap=(int)Math.ceil(hz);
        if(pacer.due(frame.getFrameTimeNanos(),frame.getPreferredFrameTimeline().getExpectedPresentationTimeNanos(),
                hz,sync,cap) && video!=null && input!=null){
            double budget=FramePacer.target(hz,cap);
            if(useLsfg && sync && armed){
                // VSync callbacks precede the TextureView traversal. Let it latch
                // the previous buffer before another EGL swap can replace it.
                // Keep the original sample time even when traversal runs late.
                int token=sequence,factor=multiplier;
                VideoOutput owner=video;
                long sample=pacer.cycleUs;
                main.post(()->{
                    if(!closed && active && sync && token==sequence && owner==video)
                        owner.tick(token,sample,true,factor,budget);
                });
            }else video.tick(sequence,useLsfg && sync?pacer.cycleUs:pacer.sampleUs,sync,multiplier,budget);
        }
        Choreographer.getInstance().postVsyncCallback(this);
    }
    @Override public void onSurfaceTextureAvailable(SurfaceTexture st,int w,int h){
        if(closed)return;
        SessionLog.event("texture available "+w+"x"+h+" hw="+screen.isHardwareAccelerated());
        video=new VideoOutput(this,st,w,h);
        if(active)prime();
    }
    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st,int w,int h){
        if(armed && sharedWidth>sharedHeight && w<h)leaveVideo("display_portrait");
        if(video!=null)video.resize(w,h);
    }
    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st){
        if(!closed && active)pause("texture_destroyed","请重新点插帧");
        if(video==null)return true;
        disconnect();
        return false; // EGL thread owns the SurfaceTexture until its window is released.
    }
    @Override public void onSurfaceTextureUpdated(SurfaceTexture st){
        if(closed||!active||video==null||video.readyToken!=sequence)return;
        long now=SystemClock.uptimeMillis();
        if(lastUpdate!=0)maxGap=Math.max(maxGap,now-lastUpdate);
        lastUpdate=now;updates++;
        if(armed)return;
        main.removeCallbacks(timeout);
        armed=true;
        badgeProbe=null;
        screen.setAlpha(1f);
        backEnabled(true);
        layer.alpha=1;layer.flags&=~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        windows.updateViewLayout(root,layer);
        sharing=3;hud.active();
        SessionLog.event("REVEAL textureUpdated=true attempt="+sequence);
    }
    void report(int token,int changed,int generated,int interpolated,long interval,long submitUs,long gpuUs,int drawn,boolean lsfg,long jobUs){
        if(!active||closed||token!=sequence)return;
        int consumed=(int)Math.round(updates*1e6/interval);
        int output=Math.min(lsfg?drawn:generated,consumed);
        Display panel=root.getDisplay();
        float modeHz=panel==null?0:panel.getMode().getRefreshRate();
        SessionLog.event("textureUpdatesPerSec="+consumed+" hudFPS="+output+" armed="+armed+" hz="+hz+
            " monitoring="+hud.monitoring()+" modeHz="+modeHz+" maxUpdateGapMs="+maxGap+" missedVsync="+pacer.missed+" busyTicks="+video.dropped);
        if(armed){
            if(lsfg && retryMode!=0 && "LSFG 4.0".equals(liveEngine) && refreshRetry.due(hz,modeHz)){
                int oldMode=layer.preferredDisplayModeId;
                try{
                    layer.preferredDisplayModeId=retryMode;
                    windows.updateViewLayout(root,layer);
                    voteView(120f);
                    SessionLog.event("REFRESH_RETRY fromMode="+oldMode+" preferredHz=120 modeId="+retryMode);
                }catch(RuntimeException ex){
                    layer.preferredDisplayModeId=oldMode;
                    SessionLog.error("refresh_retry",ex);
                }
            }
            String timing="提交 "+ms(submitUs)+"\n"+(useLsfg?"显示合成 ":"GPU 耗时 ")+ms(gpuUs);
            hud.rates(changed,output,interpolated,generated,deviceStats,timing,lsfg&&jobUs>0?ms(jobUs):"—");
            if(output<20 || video.dropped>2 || pacer.missed>2 || maxGap>100){
                SessionLog.event("LOW_RATE in="+changed+" out="+output+" submitUs="+submitUs+
                    " gpuUs="+gpuUs+" device="+deviceStats.details);
            }
        }
        updates=0;maxGap=0;pacer.missed=0;video.dropped=0;
    }
    static String ms(long us){return us<0?"—":String.format(java.util.Locale.ROOT,"%.1f ms",us/1000.0);}
    void connect(VideoOutput owner,SurfaceTexture texture){
        if(closed || owner!=video)return;
        try{
            input=texture;input.setDefaultBufferSize(width,height);surface=new Surface(input);
            if(display==null){
                display=projection.createVirtualDisplay("韩添帧",width,height,getResources().getDisplayMetrics().densityDpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,active?surface:null,null,main);
                if(display==null)throw new IllegalStateException("display");
            }else if(active)display.setSurface(surface);
            SessionLog.event("virtual display attached active="+active);
        }catch(RuntimeException ex){fail("无法连接共享画面",ex);}
    }
    void disconnect(){
        if(display!=null)try{display.setSurface(null);}catch(RuntimeException e){SessionLog.error("disconnect",e);}
        if(surface!=null){surface.release();surface=null;}
        input=null;
        if(video!=null){video.close();video=null;}
    }
    void fail(String message,Throwable error){
        SessionLog.error(message,error);
        main.post(()->{if(!closed){toast(message);stopSelf();}});
    }
    @Override public void onDestroy(){
        if(layer!=null)backEnabled(false);
        sharing=0;liveEngine=liveSize="";
        closed=true;active=false;sampler.shutdownNow();
        main.removeCallbacks(timeout);
        Choreographer.getInstance().removeVsyncCallback(this);
        if(display!=null){display.release();display=null;}
        if(projection!=null)projection.stop();
        if(hud!=null)hud.close();
        if(root!=null && root.isAttachedToWindow())windows.removeViewImmediate(root);
        disconnect();
        SessionLog.event("SESSION end");
        super.onDestroy();
    }
}
