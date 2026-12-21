package cn.filmflow.lab;

import android.graphics.SurfaceTexture;
import android.opengl.*;
import android.os.Handler;
import android.os.HandlerThread;
import java.util.concurrent.atomic.AtomicBoolean;
import static android.opengl.EGL14.*;

/** One output texture and EGL context per TextureView lifetime. */
final class VideoOutput {
    private final ProjectionService host;
    private final SurfaceTexture target;
    private final HandlerThread thread=new HandlerThread("FilmEGL");
    private final Handler worker;
    private final AtomicBoolean inputPosted=new AtomicBoolean();
    private volatile int prepared;
    // Keep at most one outstanding display request. If a submission runs
    // late, replace stale timestamps instead of discarding the next VSync.
    private static final class Tick {
        final int token,multiplier;
        final long sampleUs;
        final boolean sync;
        final double budget;
        Tick(int t,long us,boolean s,int m,double b){
            token=t;sampleUs=us;sync=s;multiplier=m;budget=b;
        }
    }
    private final java.util.concurrent.atomic.AtomicReference<Tick> latest=new java.util.concurrent.atomic.AtomicReference<>();
    private final FilmRenderer renderer;
    private final Runnable releaseIdle=this::releaseIfIdle;
    private void releaseIfIdle(){if(requested==0)renderer.releaseEngine();}
    private EGLDisplay display=EGL_NO_DISPLAY;
    private EGLContext context=EGL_NO_CONTEXT;
    private EGLSurface window=EGL_NO_SURFACE;
    private volatile int requested;
    private volatile boolean stopped;
    volatile int readyToken;
    int dropped;
    private int swapInterval=-1;
    volatile String diagnostic="waiting_EGL";

    VideoOutput(ProjectionService service,SurfaceTexture output,int width,int height){
        host=service;target=output;
        thread.start();worker=new Handler(thread.getLooper());
        renderer=new FilmRenderer(host);
        worker.post(()->{
            if(stopped)return;
            try{
                setup();
                renderer.create(width,height,this::wakeInput);
                diagnostic="waiting_input";
                host.main.post(()->host.connect(this,renderer.input));
            }catch(RuntimeException e){failure("初始化图形输出失败",e);}
        });
    }
    private void failure(String reason,RuntimeException ex){
        if(stopped)return;
        requested=0;
        host.main.post(()->{if(!stopped&&host.video==this)host.fail(reason,ex);});
    }
    private void require(boolean ok,String stage){
        if(!ok){
            SessionLog.event("EGL "+stage+" error=0x"+Integer.toHexString(eglGetError()));
            throw new IllegalStateException(stage);
        }
    }
    private void setup(){
        display=eglGetDisplay(EGL_DEFAULT_DISPLAY);
        require(display!=EGL_NO_DISPLAY && eglInitialize(display,new int[2],0,new int[2],0),"initialize");
        int[] attrs={EGL_RED_SIZE,8,EGL_GREEN_SIZE,8,EGL_BLUE_SIZE,8,EGL_ALPHA_SIZE,8,
            EGL_RENDERABLE_TYPE,0x40,EGL_SURFACE_TYPE,EGL_WINDOW_BIT,EGL_NONE};
        EGLConfig[] configs=new EGLConfig[1];
        int[] found={0};
        require(eglChooseConfig(display,attrs,0,configs,0,1,found,0)&&found[0]>0,"chooseConfig");
        context=eglCreateContext(display,configs[0],EGL_NO_CONTEXT,new int[]{EGL_CONTEXT_CLIENT_VERSION,3,EGL_NONE},0);
        require(context!=EGL_NO_CONTEXT,"context");
        window=eglCreateWindowSurface(display,configs[0],target,new int[]{EGL_NONE},0);
        require(window!=EGL_NO_SURFACE,"window");
        require(eglMakeCurrent(display,window,window,context),"makeCurrent");
    }
    void resize(int x,int y){
        worker.post(()->renderer.resize(x,y));
    }
    private volatile int generation;
    void prewarm(WarmKey key){
        int id=++generation;
        worker.removeCallbacks(releaseIdle);
        worker.post(()->{
            if(stopped||requested!=0||generation!=id||host.active)return;
            long t=System.nanoTime();
            SessionLog.event("PREWARM start key="+key);
            boolean ok=renderer.prewarm(key);
            SessionLog.event("PREWARM ready="+ok+" elapsedMs="+(System.nanoTime()-t)/1000000+" key="+key);
            host.main.post(()->{
                if(stopped||generation!=id||host.active||host.video!=this||host.closed)return;
                if(ok){
                    worker.postDelayed(releaseIdle,90000);
                    host.showStatus((key.four?"4.0":"3.1")+" 预热完成 · "+key.mult+"× · "+key.flow+"%  长按小窗开启");
                }else if(key.four)host.showStatus("4.0 预热失败 · 启动时重试");
            });
        });
    }
    void start(int token,int w,int h){
        generation++;
        worker.removeCallbacks(releaseIdle);
        prepared=0;requested=token;readyToken=0;diagnostic="waiting_frames";dropped=0;
        worker.post(()->{
            if(stopped||token!=requested)return;
            try{
                renderer.reset(w,h,token);
                if(!stopped && requested==token){
                    prepared=token;
                    if(renderer.pending.get())wakeInput();
                }
            }
            catch(RuntimeException ex){failure("无法准备插帧缓冲区",ex);}
        });
    }
    void cancel(){cancel(false);}
    void cancel(boolean warm){
        generation++;
        requested=0;prepared=0;readyToken=0;
        worker.removeCallbacks(releaseIdle);
        if(!stopped){
            if(warm)worker.postDelayed(releaseIdle,30000);
            else worker.post(renderer::releaseEngine);
        }
    }
    private void wakeInput(){wakeInput(0);}
    private void wakeInput(long delay){
        int token=prepared;
        if(token==0 || stopped || !host.useLsfg || !inputPosted.compareAndSet(false,true))return;
        worker.postDelayed(()->{
            inputPosted.set(false);
            if(stopped||requested!=token||!renderer.split()){
                if(!stopped && requested!=token && renderer.pending.get())wakeInput();
                return;
            }
            try{
                if(renderer.takeInput(System.nanoTime()/1000)){
                    cancel();
                    host.main.post(()->host.issue(token,"feedback"));
                }else if(renderer.needsProbePoll())wakeInput(2);
            }catch(RuntimeException e){failure("采集失败，请导出诊断日志",e);}
        },delay);
    }
    void tick(int token,long sampleUs,boolean sync,int multiplier,double budget){
        if(requested!=token||prepared!=token||stopped)return;
        if(latest.getAndSet(new Tick(token,sampleUs,sync,multiplier,budget))!=null){dropped++;return;}
        worker.post(this::presentLatest);
    }
    private void presentLatest(){
        Tick tick=latest.getAndSet(null);
        int token=tick.token;
        boolean sync=tick.sync;
        try{
            if(stopped||requested!=token)return;
            if(swapInterval!=(sync?1:0)){
                swapInterval=sync?1:0;
                boolean accepted=eglSwapInterval(display,swapInterval);
                SessionLog.event("EGL swapInterval="+swapInterval+" accepted="+accepted);
                if(!accepted)eglGetError();
            }
            long started=System.nanoTime();
            String error=renderer.draw(sync?tick.sampleUs:started/1000,token,tick.multiplier,tick.budget);
            if(requested!=token)return;
            if(error!=null){
                if(!error.isEmpty()){
                    cancel();
                    host.main.post(()->host.issue(token,error));
                }else if(readyToken==0)diagnostic=renderer.waiting;
                return;
            }
            long beforeSwap=System.nanoTime();
            require(eglSwapBuffers(display,window),"swap");
            long finished=System.nanoTime();
            renderer.recordSwap((finished-started)/1000,(finished-beforeSwap)/1000);
            if(readyToken!=token && requested==token){
                diagnostic="swap_OK_waiting_TextureView";
                readyToken=token;
                SessionLog.event("first EGL swap ok token="+token);
            }
        }catch(RuntimeException ex){failure("渲染失败，请导出诊断日志",ex);}
        finally{
            if(renderer.split() && renderer.pending.get())wakeInput();
        }
    }
    void close(){
        stopped=true;cancel();
        worker.post(()->{
            renderer.releaseEngine();
            if(renderer.input!=null)renderer.input.release();
            if(display!=EGL_NO_DISPLAY){
                eglMakeCurrent(display,EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT);
                if(window!=EGL_NO_SURFACE)eglDestroySurface(display,window);
                if(context!=EGL_NO_CONTEXT)eglDestroyContext(display,context);
                eglReleaseThread();
                eglTerminate(display);
            }
            target.release();
            thread.quitSafely();
        });
    }
}
