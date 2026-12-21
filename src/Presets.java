package cn.filmflow.lab;
import android.content.*;
import android.view.*;
import android.widget.*;


final class Presets {
    static final String[] specs={"原尺寸＋50%＋2倍","原尺寸＋60%＋2倍","原尺寸＋75%＋2倍"};
    static final int[] levels={50,60,75};
    static final String[] labels={"稳定观影","高清观影","高负载画质"};

    static int revision,shown;
    static void home(MainActivity a){
        LinearLayout box=a.card();
        a.presetCard=box;
        a.title(box,"观影预设","自动开启异步和垂直同步，切换时重新加载。");
        row(box,a,null);shown=revision;
        sync(a);
    }
    static void sync(MainActivity a){
        LinearLayout box=a.presetCard;
        if(box==null||a.page!=0)return;
        box.setVisibility(LsfgSettings.enabled(a)?View.VISIBLE:View.GONE);
        int flow=LsfgSettings.flowPercent(a);
        LinearLayout row=(LinearLayout)box.getChildAt(box.getChildCount()-1);
        if(!Integer.valueOf(flow).equals(row.getTag()))paint(row,flow);
    }
    static void resume(MainActivity a){
        if(shown!=revision){
            a.captureHeight=a.getPreferences(0).getInt("height",a.captureHeight);
            shown=revision;
            if(a.page==0)a.updatePreset();
        }
    }
    static void advanced(MainActivity a){
        LinearLayout box=a.card();
        a.title(box,"运动分辨率","单独调整运动分析精度，保留采集尺寸和倍率。重新开启插帧生效。");
        boolean ls=LsfgSettings.enabled(a);
        String[] items=ls?new String[]{"50%","60%","75%"}:new String[]{"50%","75%"};
        TextView[] buttons=a.segments(box,items);
        int f=ls?LsfgSettings.flowPercent(a):a.hud.getInt("flowPercent",75);
        a.mark(buttons,f==50?0:ls&&f==75?2:1);
        for(int i=0;i<buttons.length;i++){
            final int index=i;
            buttons[i].setOnClickListener(v->{
                if(ls)LsfgSettings.setFlowPercent(a,levels[index]);
                else a.hud.edit().putInt("flowPercent",index==0?50:75).apply();
                a.mark(buttons,index);
                ProjectionService host=ProjectionService.current;
                if(ls&&host!=null&&!host.active){host.resetQuality();host.restart();}
            });
        }
    }
    static void paint(LinearLayout row,int level){
        row.setTag(level);
        int radius=Math.round(10*row.getResources().getDisplayMetrics().density);
        for(int i=0;i<3;i++){
            TextView b=(TextView)row.getChildAt(i);
            boolean active=level==levels[i];
            b.setSelected(active);
            b.setTextColor(active?Ink.BG:Ink.TEXT);
            b.setBackground(Ink.shape(active?Ink.accent:Ink.CARD,radius,active?0:Ink.LINE));
        }
    }
    static void row(LinearLayout body,Context ctx,Runnable changed){
        float d=ctx.getResources().getDisplayMetrics().density;
        int g=Math.round(4*d);
        boolean home=ctx instanceof MainActivity;
        if(!home){
            TextView hint=new TextView(ctx);hint.setText("观影预设 · 切换时重新加载");
            hint.setTextSize(12);hint.setTextColor(Ink.MUTED);hint.setPadding(0,g,0,g);
            body.addView(hint,-1,-2);
        }
        LinearLayout row=new LinearLayout(ctx);
        row.setPadding(0,g,0,2*g);
        for(int i=0;i<3;i++){
            int level=levels[i];
            TextView b=new TextView(ctx);
            String label=labels[i], spec=specs[i];
            android.text.SpannableString caption=new android.text.SpannableString(label+"\n"+spec);
            caption.setSpan(new android.text.style.RelativeSizeSpan(.78f),label.length()+1,caption.length(),android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            caption.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD),0,label.length(),android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            b.setText(caption);b.setContentDescription(label+"（"+spec+"）");
            b.setLineSpacing(2*d,1f);
            b.setAutoSizeTextTypeUniformWithConfiguration(10,home?14:13,1,android.util.TypedValue.COMPLEX_UNIT_SP);
            b.setMaxLines(3);
            b.setGravity(Gravity.CENTER);
            b.setMinHeight(Math.round(62*d));b.setPadding(0,g,0,g);
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-2,1);
            if(i>0)lp.leftMargin=g;
            row.addView(b,lp);
            b.setOnClickListener(v->{
                if(ProjectionService.sharing==2){Toast.makeText(ctx,"引擎准备中，请稍候",Toast.LENGTH_SHORT).show();return;}
                if(!LsfgSettings.enabled(ctx))return;
                LsfgSettings.setFlowPercent(ctx,level);LsfgSettings.setMultiplier(ctx,2);
                ctx.getSharedPreferences("lsfg",0).edit().putBoolean("async",true).apply();
                ctx.getSharedPreferences("floating_hud",0).edit().putBoolean("vsync",true).apply();
                SharedPreferences main=home?((MainActivity)ctx).getPreferences(0):ctx.getSharedPreferences(MainActivity.class.getName(),0);
                main.edit().putInt("height",CaptureSize.NATIVE).apply();
                revision++;
                SessionLog.event("PRESET_APPLY flow="+level+" four="+LsfgSettings.four(ctx)+" home="+home);
                ProjectionService host=ProjectionService.current;
                if(host!=null)host.applyPreset();
                if(changed!=null)changed.run();
                paint(row,level);
                if(home){
                    MainActivity a=(MainActivity)ctx;a.captureHeight=CaptureSize.NATIVE;shown=revision;a.updatePreset();
                }
            });
        }
        body.addView(row,-1,-2);
        ProjectionService current=ProjectionService.current;
        paint(row,!home&&current!=null&&current.active?current.lsfgPercent:LsfgSettings.flowPercent(ctx));
    }
}
