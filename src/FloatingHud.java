package cn.filmflow.lab;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.graphics.Insets;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.Layout;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.WindowMetrics;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Switch;

/** Two small independent windows. Only the badge changes opacity. Main thread only. */
final class FloatingHud {
    private static final int INK=Ink.BG, WHITE=Ink.TEXT, SOFT=Ink.MUTED;
    private enum State { IDLE, WAITING, PLAYING }
    private final Context context;
    private final WindowManager windows;
    private final Runnable start,pause,restart,stop,openApp;
    private final Runnable syncChanged;
    private final SharedPreferences prefs;
    private final TextView badge;
    private final Runnable hold;
    private final LoadingRing ring=new LoadingRing();
    // Only visible while preparing. Estimate cold start, then wait for
    // actual engine-ready and first-surface callbacks to finish the ring.
    private final class LoadingRing extends Drawable implements Runnable {
        final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
        final Path track=new Path(),part=new Path();
        final PathMeasure measure=new PathMeasure();
        long started;
        float fraction;
        boolean ready;
        @Override protected void onBoundsChange(Rect b){
            float pad=Math.max(1,dp(2)),r=Math.min(dp(24),b.height()/2f)-pad;
            track.reset();
            track.addRoundRect(pad,pad,b.width()-pad,b.height()-pad,r,r,Path.Direction.CW);
            measure.setPath(track,true);
        }
        void start(){
            ready=false;started=SystemClock.uptimeMillis();
            pen.setColor(Ink.accent);pen.setStrokeWidth(Math.max(2,dp(2)));
            pen.setStyle(Paint.Style.STROKE);pen.setStrokeCap(Paint.Cap.ROUND);
            badge.setForeground(this);
            run();
        }
        void hide(){
            badge.removeCallbacks(this);
            badge.setForeground(null);
        }
        @Override public void run(){
            badge.removeCallbacks(this);
            if(!attached || state!=State.WAITING)return;
            fraction=ready?.96f:Math.min(.90f,.05f+(SystemClock.uptimeMillis()-started)/8800f);
            invalidateSelf();
            if(!ready && fraction<.90f)badge.postDelayed(this,60);
        }
        @Override public void draw(Canvas c){
            part.reset();measure.getSegment(0,measure.getLength()*fraction,part,true);
            c.drawPath(part,pen);
        }
        @Override public void setAlpha(int alpha){pen.setAlpha(alpha);}
        @Override public void setColorFilter(ColorFilter filter){pen.setColorFilter(filter);}
        @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
    }
    private final WindowManager.LayoutParams slot=window();
    private final Rect bounds=new Rect();
    private final int slop;
    private ScrollView panel;
    private TextView summary,engineTitle;
    private String engineName="",captureInfo="";
    private State state=State.IDLE;
    private boolean attached,dragging,held;
    private volatile int monitorMode;
    boolean monitoring(){return monitorMode!=HudMetrics.OFF;}
    private boolean vertical,expanded,column;
    private long dismissedDown=-1;
    private CharSequence headline="长按插帧";
    private final HudMetrics metrics=new HudMetrics();
    private float fx,fy,downX,downY;
    private int size,opacity,originX,originY;

    FloatingHud(Context context,WindowManager windows,Runnable start,Runnable pause,Runnable restart,
                Runnable stop,Runnable openApp,Runnable syncChanged){
        this.context=context;
        this.windows=windows;
        this.start=start;
        this.pause=pause;this.restart=restart;
        this.stop=stop;
        this.openApp=openApp;
        this.syncChanged=syncChanged;
        prefs=context.getSharedPreferences("floating_hud",Context.MODE_PRIVATE);
        if(prefs.getInt("multiplier",2)==4)prefs.edit().putInt("multiplier",2).apply();
        if(prefs.getInt("lastFixed",2)==4)prefs.edit().putInt("lastFixed",2).apply();
        Ink.load(prefs);
        fx=prefs.getFloat("x",.98f);
        fy=prefs.getFloat("y",.18f);
        size=11;
        opacity=clamp(prefs.getInt("opacity",92),30,100);
        monitorMode=HudMetrics.mode(prefs.getInt("monitorMode",-1),prefs.getBoolean("performance",false));
        vertical=prefs.getBoolean("monitorVertical",true);
        slop=ViewConfiguration.get(context).getScaledTouchSlop();
        badge=text(headline.toString(),size,Ink.accent);
        hold=()->{held=true;badge.performLongClick();};
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setSingleLine(true);
        badge.setEllipsize(TextUtils.TruncateAt.END);
        badge.setFontFeatureSettings("tnum");
        badge.setGravity(Gravity.CENTER);
        badge.setMinWidth(dp(78));
        badge.setMinHeight(dp(38));
        badge.setPadding(dp(13),dp(6),dp(13),dp(6));
        badge.setBackground(badgeBackground(24));
        badge.setOnClickListener(v->{
            if(panel!=null)dismiss();else openSettings();
        });
        badge.setOnLongClickListener(v->{
            dismiss();
            if(state==State.IDLE)start.run();else pause.run();
            return true;
        });
        // Keep the input window unchanged even at minimum visual opacity.
        badge.setAlpha(opacity/100f);
        badge.setOnTouchListener(this::touch);
    }

    private static WindowManager.LayoutParams window(){
        WindowManager.LayoutParams lp=new WindowManager.LayoutParams(-2,-2,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE |
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL |
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT);
        lp.setFitInsetsTypes(0);
        lp.gravity=Gravity.TOP|Gravity.LEFT;
        lp.layoutInDisplayCutoutMode=WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        return lp;
    }
    private int dp(int n){return Math.round(n*context.getResources().getDisplayMetrics().density);}
    private GradientDrawable badgeBackground(int radius){
        GradientDrawable d=new GradientDrawable();
        d.setColor(INK);
        d.setCornerRadius(dp(radius));
        return d;
    }
    private GradientDrawable background(int color,int radius){
        GradientDrawable d=badgeBackground(radius);
        d.setColor(color);
        d.setStroke(Math.max(1,dp(1)),0x63796646);
        return d;
    }
    private TextView text(String s,int sp,int color){
        TextView v=new TextView(context);
        v.setTextSize(sp);v.setTextColor(color);v.setText(s);
        return v;
    }
    private void measureBounds(){
        WindowMetrics m=windows.getCurrentWindowMetrics();
        // A hidden navigation bar or tablet taskbar must not reserve a strip
        // along the edge of a full-screen movie.
        Insets i=m.getWindowInsets().getInsets(
            WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
        int gap=0;
        bounds.set(i.left+gap,i.top+gap,m.getBounds().width()-i.right-gap,
            m.getBounds().height()-i.bottom-gap);
    }
    private static int clamp(int value,int lo,int hi){return Math.max(lo,Math.min(value,hi));}
    private void layout(){
        badge.setMaxWidth(Math.max(1,bounds.width()));
        badge.measure(0,0);
        int oldX=slot.x,oldY=slot.y,oldW=slot.width,oldH=slot.height;
        slot.width=badge.getMeasuredWidth();
        slot.height=badge.getMeasuredHeight();

        slot.x=bounds.left+Math.round(fx*Math.max(0,bounds.width()-slot.width));
        slot.y=bounds.top+Math.round(fy*Math.max(0,bounds.height()-slot.height));
        if(compact){
            slot.x=bounds.left+dock.x;
            slot.y=bounds.top+dock.y;
        }
        if(attached && (oldX!=slot.x || oldY!=slot.y || oldW!=slot.width ||
            oldH!=slot.height))windows.updateViewLayout(badge,slot);
    }
    void show(){
        if(attached)return;
        measureBounds();layout();
        windows.addView(badge,slot);
        attached=true;armCompact();
        prefs.registerOnSharedPreferenceChangeListener(themeChanged);
    }
    void reposition(){
        dismiss();
        badge.removeCallbacks(hold);
        measureBounds();if(compact)positionCompact();updateBadge();
    }
    private boolean compact,touching,restoreOnly,multi;
    private int outputRate=-1;
    private final Runnable shrink=this::compactBadge;
    private boolean canShrink(){
        return attached&&!touching&&panel==null&&state==State.PLAYING
            &&monitorMode==HudMetrics.OFF&&!compact;
    }
    private void armCompact(){
        badge.removeCallbacks(shrink);
        if(canShrink())badge.postDelayed(shrink,5000);
    }
    private void compactBadge(){
        if(!canShrink())return;
        if(outputRate<0){armCompact();return;}
        compact=true;
        measureBounds();
        positionCompact();
        updateBadge();
    }
    private final BadgeDock dock=new BadgeDock();
    private void positionCompact(){
        int pillW=Math.max(dp(38),(int)Math.ceil(badge.getPaint().measureText("888"))+dp(10));
        int pillH=Math.max(dp(26),badge.getLineHeight()+dp(4));
        dock.place(bounds.width(),bounds.height(),fx,fy,Math.max(dp(72),pillW),
            Math.max(dp(64),pillH),pillW,pillH);
        badge.setMinWidth(dock.w);badge.setMinHeight(dock.h);
        badge.setBackground(new android.graphics.drawable.InsetDrawable(
            badgeBackground(10),dock.l,dock.t,dock.r,dock.b));
        badge.setPadding(dock.l,dock.t,dock.r,dock.b);
    }
    private void revealBadge(){
        badge.removeCallbacks(shrink);
        if(!compact)return;
        compact=false;
        badge.setMinWidth(dp(78));badge.setMinHeight(dp(38));
        badge.setBackground(badgeBackground(24));
        badge.setPadding(dp(13),dp(6),dp(13),dp(6));
        updateBadge();
    }
    private boolean touch(View v,MotionEvent e){
        int action=e.getActionMasked();
        if(action==MotionEvent.ACTION_DOWN){
            if(opacity==30)SessionLog.event("HUD down minOpacity compact="+compact+" state="+state);
            touching=true;restoreOnly=compact;multi=false;
            revealBadge();
        }else if(action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL){
            if(opacity==30)SessionLog.event("HUD end cancel="+(action==MotionEvent.ACTION_CANCEL)
                +" drag="+dragging+" long="+held+" multi="+multi+" restore="+restoreOnly);
            touching=false;armCompact();
        }
        switch(e.getActionMasked()){
            case MotionEvent.ACTION_DOWN:
                measureBounds();
                downX=e.getRawX();downY=e.getRawY();
                originX=slot.x;originY=slot.y;
                held=dragging=false;
                v.postDelayed(hold,Math.max(450,ViewConfiguration.getLongPressTimeout()));
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
                v.removeCallbacks(hold);
                multi=true;
                break;
            case MotionEvent.ACTION_MOVE:
                if(held||multi)break;
                int dx=Math.round(e.getRawX()-downX),dy=Math.round(e.getRawY()-downY);
                if(!dragging && Math.hypot(dx,dy)<=slop)break;
                dragging=true;
                v.removeCallbacks(hold);
                dismiss();
                slot.x=clamp(originX+dx,bounds.left,bounds.right-slot.width);
                slot.y=clamp(originY+dy,bounds.top,bounds.bottom-slot.height);
                fx=(float)(slot.x-bounds.left)/Math.max(1,bounds.width()-slot.width);
                fy=(float)(slot.y-bounds.top)/Math.max(1,bounds.height()-slot.height);
                if(attached)windows.updateViewLayout(badge,slot);
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                v.removeCallbacks(hold);
                if(dragging){
                    prefs.edit().putFloat("x",fx).putFloat("y",fy).apply();
                    layout();
                }
                else if(!restoreOnly && !multi && !held && e.getDownTime()!=dismissedDown && e.getActionMasked()==MotionEvent.ACTION_UP)
                    v.performClick();
                dragging=false;
                break;
        }
        return true;
    }
    private final Runnable normal=()->label("长按插帧");
    private void label(CharSequence s){
        headline=s;
        updateBadge();
    }
    private SpannableStringBuilder metricText(boolean compact){
        SpannableStringBuilder content=new SpannableStringBuilder(headline);
        String details=metrics.details(monitorMode);
        String data=details.isEmpty()?"正在采集性能数据…":details;
        if(compact)data=data.replace("进程 CPU ","CPU ").replace("电池温度 ","电池 ")
            .replace("热状态 ","热 ").replace("GPU 耗时 ","GPU用时 ").replace(" ms","ms");
        String separator=column?"\n":compact?"  ":"   ·   ";
        int first=content.length();
        content.append(separator).append(data.replace("\n",separator));
        content.setSpan(new ForegroundColorSpan(SOFT),first,content.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        float scale=Math.max(11f,size*.84f)/size;
        content.setSpan(new RelativeSizeSpan(scale),first,content.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return content;
    }
    private void updateBadge(){
        if(compact){
            badge.setText(Integer.toString(outputRate));
            if(attached)layout();
            return;
        }
        boolean showDetails=monitorMode!=HudMetrics.OFF&&state==State.PLAYING;
        boolean stacked=showDetails&&vertical;
        if(expanded!=showDetails||column!=stacked){
            expanded=showDetails;column=stacked;
            badge.setSingleLine(!column);
            badge.setGravity(column?Gravity.START|Gravity.CENTER_VERTICAL:Gravity.CENTER);
            badge.setBackground(badgeBackground(column?14:24));
        }
        int lines=column?1+HudMetrics.rows(metrics.details(monitorMode)):1;
        badge.setMaxLines(lines);
        if(expanded){
            // Respect the chosen text size when possible. Compact labels before
            // shrinking the whole line, so portrait windows keep all readings.
            float available=Math.max(1,bounds.width()-badge.getPaddingLeft()-badge.getPaddingRight()-dp(2));
            SpannableStringBuilder content=metricText(false);
            float width=Layout.getDesiredWidth(content,badge.getPaint());
            if(!column&&width>available){
                content=metricText(true);
                width=Layout.getDesiredWidth(content,badge.getPaint());
            }
            float fit=available/Math.max(1,width);
            if(column){
                int h=Math.max(1,bounds.height()-badge.getPaddingTop()-badge.getPaddingBottom());
                fit=Math.min(fit,h/((lines+.5f)*badge.getPaint().getFontSpacing()));
            }
            if(fit<1)content.setSpan(new RelativeSizeSpan(fit),0,content.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            badge.setText(content);
        }else badge.setText(headline);
        if(attached&&!dragging)layout();
    }
    void idle(String message){
        dismiss();
        ring.hide();
        state=State.IDLE;
        revealBadge();armCompact();
        metrics.clear();
        engineName="";
        badge.removeCallbacks(normal);
        if(TextUtils.isEmpty(message))normal.run();
        else{label(message);badge.postDelayed(normal,3200);}
    }
    void preparing(){
        dismiss();
        badge.removeCallbacks(normal);
        state=State.WAITING;
        revealBadge();
        metrics.clear();
        engineName="";
        label("准备中 · 长按取消");
        ring.start();
    }
    void ready(){
        if(state==State.WAITING){ring.ready=true;ring.run();}
    }
    void engine(String name){
        String next=name==null?"":name.trim();
        if(next.equals(engineName))return;
        boolean previous=usingLsfg();
        engineName=next;
        if(panel==null)return;
        if(previous!=usingLsfg()){
            // A fallback can happen while settings are open. Do not keep
            // controls for the old engine visible after the switch.
            dismiss();
            if(state==State.PLAYING)openSettings();
        }else if(engineTitle!=null)engineTitle.setText(engineText());
    }
    private boolean usingLsfg(){
        return engineName.isEmpty()?LsfgSettings.enabled(context):engineName.startsWith("LSFG");
    }
    void captureSize(int w,int h,int x,int y){
        captureInfo="采集 "+x+"×"+y+(w==x && h==y?" · 原尺寸":" · 共享 "+w+"×"+h);
        if(engineTitle!=null)engineTitle.setText(engineText());
    }
    private String engineText(){
        return engineLabel()+(captureInfo.isEmpty()?"":"\n"+captureInfo);
    }
    private String engineLabel(){
        if(state!=State.IDLE && engineName.startsWith("LSFG"))return engineName;
        if(state==State.WAITING && engineName.isEmpty())return "正在确认引擎";
        boolean ls=usingLsfg();
        int factor=ls?LsfgSettings.multiplier(context):prefs.getInt("multiplier",2);
        String label=ls?(LsfgSettings.four(context)?"LSFG 4.0":"LSFG 3.1"):
            (engineName.isEmpty()?"独立算法":engineName);
        return label+" · "+(factor==0?"自适应":factor+"×")+(state==State.IDLE?" · 待启动":"");
    }
    // Only sample the existing waiting badge. Never paint a test pattern over a film.
    FrameGuard.Badge template(){
        int w=badge.getWidth(),h=badge.getHeight();
        if(state!=State.WAITING||!attached||w<=0||h<=0)return null;
        Rect display=windows.getMaximumWindowMetrics().getBounds();
        int[] position=new int[2];badge.getLocationOnScreen(position);
        android.graphics.Bitmap bitmap=android.graphics.Bitmap.createBitmap(w,h,android.graphics.Bitmap.Config.ARGB_8888);
        badge.draw(new android.graphics.Canvas(bitmap));
        android.graphics.Bitmap small=android.graphics.Bitmap.createScaledBitmap(bitmap,FrameGuard.W,FrameGuard.H,true);
        int[] rgb=new int[FrameGuard.W*FrameGuard.H];
        small.getPixels(rgb,0,FrameGuard.W,0,0,FrameGuard.W,FrameGuard.H);
        if(small!=bitmap)small.recycle();
        bitmap.recycle();
        return new FrameGuard.Badge((float)position[0]/display.width(),1f-(float)(position[1]+h)/display.height(),
                (float)w/display.width(),(float)h/display.height(),rgb);
    }
    void active(){
        badge.removeCallbacks(normal);
        ring.hide();
        dismiss();
        outputRate=-1;state=State.PLAYING;armCompact();
        label("– → – FPS");
    }
    void rates(int input,int output,int interpolated,int motion,HudMetrics.Hardware hw,String timing,String job){
        if(state!=State.PLAYING)return;
        if(compact && outputRate==output && !monitoring() && panel==null
                && headline.toString().equals(input+" → "+output+" FPS"))return;
        outputRate=output;
        metrics.update(hw,interpolated,motion,timing,job);
        String left=input+" → ";
        SpannableString s=new SpannableString(left+output+" FPS");
        s.setSpan(new ForegroundColorSpan(WHITE),0,left.length(),0);
        headline=s;
        updateBadge();
        updateSummary();
    }
    private void updateSummary(){
        if(summary==null)return;
        if(state!=State.PLAYING){
            summary.setText(state==State.IDLE?"原片播放":"正在准备插帧");
            return;
        }
        summary.setText(headline);
    }
    private TextView action(String title,int fg,int bg,Runnable run){
        TextView b=text(title,15,fg);
        b.setGravity(Gravity.CENTER);b.setMinHeight(dp(44));
        b.setPadding(dp(6),0,dp(6),0);
        b.setBackground(background(bg,12));
        b.setOnClickListener(v->{dismiss();run.run();});
        return b;
    }
    private void slider(LinearLayout body){
        LinearLayout line=new LinearLayout(context);
        line.setPadding(0,dp(8),0,0);
        line.addView(text("不透明度",14,WHITE),new LinearLayout.LayoutParams(0,-2,1));
        TextView caption=text("",14,Ink.accent);caption.setFontFeatureSettings("tnum");
        line.addView(caption);body.addView(line,-1,-2);
        SeekBar s=new SeekBar(context);
        s.setMin(30);s.setMax(100);
        s.setProgress(opacity);
        s.setContentDescription("悬浮窗不透明度");
        s.setProgressTintList(ColorStateList.valueOf(Ink.accent));
        s.setThumbTintList(ColorStateList.valueOf(Ink.accent));
        Runnable refresh=()->caption.setText(opacity+"%");
        refresh.run();
        s.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar bar,int value,boolean user){
                if(!user)return;
                opacity=clamp(value,30,100);
                badge.setAlpha(opacity/100f);
                refresh.run();
                prefs.edit().putInt("opacity",value).apply();
            }
            public void onStartTrackingTouch(SeekBar bar){}
            public void onStopTrackingTouch(SeekBar bar){SessionLog.event("HUD opacity="+opacity);}
        });
        body.addView(s,-1,dp(40));
    }
    private LinearLayout choices(LinearLayout body,TextView[] buttons,int offset,String... labels){
        LinearLayout row=new LinearLayout(context);
        row.setPadding(0,dp(5),0,0);
        for(int i=0;i<labels.length;i++){
            TextView b=text(labels[i],14,WHITE);
            b.setGravity(Gravity.CENTER);
            b.setMinHeight(dp(40));
            b.setFontFeatureSettings("tnum");
            LinearLayout.LayoutParams cell=new LinearLayout.LayoutParams(0,-2,1);
            if(i>0)cell.leftMargin=dp(5);
            row.addView(b,cell);
            buttons[offset+i]=b;
        }
        body.addView(row,-1,-2);
        return row;
    }
    private void mark(TextView button,boolean selected){
        button.setSelected(selected);
        button.setTextColor(selected?INK:WHITE);
        button.setBackground(background(selected?Ink.accent:0xff252422,10));
    }
    private void rateControls(LinearLayout body){
        final int[] fps={0,30,48,50,60,72,90,100,120,144};
        TextView[] modes=new TextView[2],factors=new TextView[2],rates=new TextView[fps.length];
        choices(body,modes,0,"自适应","固定倍率");
        LinearLayout multiplier=choices(body,factors,0,"2×","3×");
        TextView caption=text("",14,WHITE);
        caption.setPadding(0,dp(10),0,0);
        body.addView(caption,-1,-2);
        choices(body,rates,0,"自动","30","48","50","60");
        choices(body,rates,5,"72","90","100","120","144");
        Runnable refresh=()->{
            int factor=prefs.getInt("multiplier",2);
            int target=prefs.getInt("fps",0);
            boolean fixed=factor!=0;
            mark(modes[0],!fixed);mark(modes[1],fixed);
            multiplier.setVisibility(fixed?View.VISIBLE:View.GONE);
            for(int i=0;i<factors.length;i++)mark(factors[i],factor==i+2);
            caption.setText((fixed?"输出上限":"目标帧率")+"   "+
                (target==0?"自动":target+" FPS"));
            for(int i=0;i<rates.length;i++)mark(rates[i],target==fps[i]);
        };
        modes[0].setOnClickListener(v->setRate("multiplier",0,refresh));
        modes[1].setOnClickListener(v->setRate("multiplier",
            clamp(prefs.getInt("lastFixed",prefs.getInt("multiplier",2)),2,3),refresh));
        for(int i=0;i<factors.length;i++){
            int factor=i+2;
            factors[i].setOnClickListener(v->setRate("multiplier",factor,refresh));
        }
        for(int i=0;i<rates.length;i++){
            int value=fps[i];
            rates[i].setOnClickListener(v->setRate("fps",value,refresh));
        }
        refresh.run();
    }
    private void setRate(String key,int value,Runnable refresh){
        if(prefs.getInt(key,key.equals("multiplier")?2:key.equals("flowPercent")?100:0)==value)return;
        SharedPreferences.Editor editor=prefs.edit().putInt(key,value);
        if(key.equals("multiplier")&&value>0)editor.putInt("lastFixed",value);
        editor.apply();
        refresh.run();
        syncChanged.run();
    }
    private void motionControls(LinearLayout body,boolean lsfg){
        int[] values=lsfg?new int[]{50,75}:new int[]{50,75,100};
        TextView[] buttons=new TextView[values.length];
        TextView title=text(lsfg?"运动分辨率":"运动估计分辨率",14,WHITE);
        title.setPadding(0,dp(8),0,0);body.addView(title,-1,-2);
        if(lsfg)choices(body,buttons,0,"50%","75%");else choices(body,buttons,0,"50%","75%","100%");
        Runnable refresh=()->{
            int scale=lsfg?LsfgSettings.flowPercent(context):prefs.getInt("flowPercent",100);
            for(int i=0;i<values.length;i++)mark(buttons[i],scale==values[i]);
        };
        for(int i=0;i<values.length;i++){
            int value=values[i];
            buttons[i].setOnClickListener(v->{
                if(lsfg){
                    LsfgSettings.setFlowPercent(context,value);
                    refresh.run();
                }else setRate("flowPercent",value,refresh);
            });
        }
        refresh.run();
        TextView note=text(lsfg?"修改后重启插帧生效":"调低可减少计算量",12,SOFT);
        note.setPadding(0,dp(6),0,dp(4));body.addView(note,-1,-2);
    }
    private void openSettings(){
        if(!attached||panel!=null)return;
        measureBounds();
        panel=new ScrollView(context);
        panel.setBackground(background(INK,20));
        panel.setOnTouchListener((v,event)->{
            if(event.getActionMasked()!=MotionEvent.ACTION_OUTSIDE)return false;
            dismissedDown=event.getDownTime();
            dismiss();
            return true;
        });
        LinearLayout body=new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16),dp(12),dp(16),dp(12));
        panel.addView(body,-1,-2);
        LinearLayout header=new LinearLayout(context);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView dot=text("●",13,state==State.PLAYING?Ink.JADE:Ink.accent);
        dot.setPadding(0,0,dp(9),0);
        header.addView(dot);
        engineTitle=text(engineText(),13,WHITE);
        engineTitle.setLineSpacing(dp(3),1);
        header.addView(engineTitle,new LinearLayout.LayoutParams(0,-2,1));
        header.addView(action("收起",Ink.accent,INK,()->{}),dp(58),dp(44));
        body.addView(header,-1,-2);
        summary=text("",28,Ink.accent);
        summary.setFontFeatureSettings("tnum");
        summary.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        summary.setPadding(0,dp(5),0,dp(12));
        updateSummary();
        body.addView(summary,-1,-2);
        boolean idle=state==State.IDLE;
        LinearLayout actions=new LinearLayout(context);
        actions.addView(action(idle?"开启插帧":state==State.WAITING?"取消启动":"关闭插帧",
            INK,Ink.accent,idle?start:pause),new LinearLayout.LayoutParams(0,-2,1));
        if(state==State.PLAYING){
            actions.addView(new View(context),dp(8),1);
            actions.addView(action("重启插帧",WHITE,0xff252422,restart),
                new LinearLayout.LayoutParams(0,-2,1));
        }
        body.addView(actions,-1,-2);
        boolean lsfg=usingLsfg();
        if(lsfg && !LsfgSettings.four(context)){
            TextView mode=text("固定倍率 · 自动上限",14,WHITE);
            mode.setPadding(0,dp(12),0,0);
            body.addView(mode,-1,-2);
            TextView[] factors=new TextView[2];
            choices(body,factors,0,"2×","3× 实验");
            Runnable update=()->{
                int selected=LsfgSettings.multiplier(context);
                for(int i=0;i<factors.length;i++)mark(factors[i],i+2==selected);
            };
            for(int i=0;i<factors.length;i++){
                int factor=i+2;
                factors[i].setOnClickListener(v->{LsfgSettings.setMultiplier(context,factor);update.run();});
            }
            update.run();
        }else if(!lsfg)rateControls(body);
        motionControls(body,lsfg);
        Switch vsync=new Switch(context);
        Ink.tint(vsync);
        vsync.setText("垂直同步");vsync.setTextColor(WHITE);vsync.setTextSize(15);
        vsync.setChecked(prefs.getBoolean("vsync",true));
        vsync.setOnCheckedChangeListener((item,on)->{
            prefs.edit().putBoolean("vsync",on).apply();
            syncChanged.run();
        });
        body.addView(vsync,-1,dp(42));
        Switch monitor=new Switch(context);
        monitor.setText("性能监控");monitor.setTextColor(WHITE);monitor.setTextSize(15);
        Ink.tint(monitor);monitor.setChecked(monitorMode!=HudMetrics.OFF);
        body.addView(monitor,-1,dp(44));
        TextView[] levels=new TextView[2];
        LinearLayout levelRow=choices(body,levels,0,"简略","详细");
        TextView[] directions=new TextView[2];
        LinearLayout directionRow=choices(body,directions,0,"横排","竖排");
        TextView reference=text("进程 CPU 按单核计，可能超过 100%",12,SOFT);
        reference.setPadding(0,dp(6),0,dp(8));
        body.addView(reference,-1,-2);
        Runnable refreshMonitor=()->{
            for(int i=0;i<levels.length;i++)mark(levels[i],monitorMode==i+1);
            levelRow.setVisibility(monitorMode==HudMetrics.OFF?View.GONE:View.VISIBLE);
            directionRow.setVisibility(monitorMode!=HudMetrics.OFF?View.VISIBLE:View.GONE);
            reference.setVisibility(monitorMode==HudMetrics.FULL?View.VISIBLE:View.GONE);
            mark(directions[0],!vertical);mark(directions[1],vertical);
        };
        refreshMonitor.run();
        for(int i=0;i<directions.length;i++){
            boolean stacked=i==1;
            directions[i].setOnClickListener(v->{
                vertical=stacked;
                prefs.edit().putBoolean("monitorVertical",vertical).apply();
                refreshMonitor.run();updateBadge();placePanel();
            });
        }
        for(int i=0;i<levels.length;i++){
            int mode=i+1;
            levels[i].setOnClickListener(v->{
                monitorMode=mode;
                prefs.edit().putInt("monitorMode",mode).apply();
                refreshMonitor.run();updateBadge();placePanel();
            });
        }
        monitor.setOnCheckedChangeListener((v,on)->{
            if(!on)prefs.edit().putInt("lastMonitor",monitorMode).apply();
            monitorMode=on?clamp(prefs.getInt("lastMonitor",HudMetrics.BRIEF),1,2):HudMetrics.OFF;
            prefs.edit().putInt("monitorMode",monitorMode).apply();
            refreshMonitor.run();updateBadge();placePanel();
        });
        TextView more=text("更多  ▾",14,Ink.accent);
        more.setGravity(Gravity.CENTER_VERTICAL);
        body.addView(more,-1,dp(44));
        LinearLayout extras=new LinearLayout(context);
        extras.setOrientation(LinearLayout.VERTICAL);extras.setVisibility(View.GONE);
        body.addView(extras,-1,-2);
        more.setOnClickListener(v->{
            boolean show=extras.getVisibility()!=View.VISIBLE;
            extras.setVisibility(show?View.VISIBLE:View.GONE);
            more.setText(show?"更多  ▴":"更多  ▾");
            placePanel();
            if(show)extras.post(()->{if(panel!=null)panel.smoothScrollTo(0,extras.getBottom());});
        });
        slider(extras);
        LinearLayout row=new LinearLayout(context);
        row.setPadding(0,dp(8),0,0);
        if(openApp!=null){
            row.addView(action("返回应用",WHITE,0xff252422,openApp),
                new LinearLayout.LayoutParams(0,-2,1));
            row.addView(new View(context),dp(8),1);
        }
        row.addView(action("结束共享",Ink.RED,0xff252422,stop),
            new LinearLayout.LayoutParams(0,-2,1));
        extras.addView(row,-1,-2);
        WindowManager.LayoutParams p=window();
        p.flags|=WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH;
        measurePanel(p);
        try{windows.addView(panel,p);}
        catch(WindowManager.BadTokenException | SecurityException ex){
            panel=null;summary=null;engineTitle=null;
            stop.run();
        }
    }
    private void placePanel(){
        if(panel==null)return;
        WindowManager.LayoutParams p=(WindowManager.LayoutParams)panel.getLayoutParams();
        measurePanel(p);
        windows.updateViewLayout(panel,p);
    }
    private void measurePanel(WindowManager.LayoutParams p){
        p.width=Math.max(1,Math.min(dp(338),bounds.width()));
        int maxHeight=Math.max(1,Math.min(dp(610),Math.round(bounds.height()*.86f)));
        int gap=dp(8);
        int above=slot.y-bounds.top-gap,below=bounds.bottom-slot.y-slot.height-gap;
        int left=slot.x-bounds.left-gap,right=bounds.right-slot.x-slot.width-gap;
        boolean side=Math.max(left,right)>=p.width;
        if(!side){
            // A long horizontal strip can leave more space above than below.
            // Keep the remaining settings reachable by vertical scrolling.
            if(Math.max(above,below)>=dp(144))maxHeight=Math.min(maxHeight,Math.max(above,below));
            else if(Math.max(left,right)>=dp(250)){
                p.width=Math.max(left,right);
                side=true;
            }
        }
        panel.measure(View.MeasureSpec.makeMeasureSpec(p.width,View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(maxHeight,View.MeasureSpec.AT_MOST));
        p.height=panel.getMeasuredHeight();
        int x=side?(left>=right?slot.x-p.width-gap:slot.x+slot.width+gap):slot.x;
        int y=side?slot.y:(below>=above?slot.y+slot.height+gap:slot.y-p.height-gap);
        p.x=clamp(x,bounds.left,bounds.right-p.width);
        p.y=clamp(y,bounds.top,bounds.bottom-p.height);
    }
    private void dismiss(){
        if(panel==null)return;
        windows.removeViewImmediate(panel);
        panel=null;summary=null;engineTitle=null;armCompact();
    }
    private final SharedPreferences.OnSharedPreferenceChangeListener themeChanged=this::onTheme;
    private void onTheme(SharedPreferences p,String key){
        if(!attached||!Ink.THEME.equals(key))return;
        Ink.load(p);
        badge.setTextColor(Ink.accent);
        if(panel!=null){dismiss();openSettings();}
    }
    void close(){
        prefs.unregisterOnSharedPreferenceChangeListener(themeChanged);
        ring.hide();
        dismiss();
        badge.removeCallbacks(normal);badge.removeCallbacks(hold);
        badge.removeCallbacks(shrink);
        if(attached)windows.removeViewImmediate(badge);
        attached=false;
    }
}
