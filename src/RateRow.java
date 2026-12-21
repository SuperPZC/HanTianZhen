package cn.filmflow.lab;
import android.content.Context;
import android.widget.*;
import android.view.Gravity;
import android.graphics.Typeface;

/** Called by the floating panel immediately after its start/stop row. */
final class RateRow {
    static void add(LinearLayout body,Context ctx,TextView title,Runnable restart){
        if(!LsfgSettings.enabled(ctx)||ProjectionService.sharing==2)return;
        if(LsfgSettings.four(ctx)){Presets.row(body,ctx,null);return;}
        float density=ctx.getResources().getDisplayMetrics().density;
        int gap=Math.round(5*density);
        LinearLayout row=new LinearLayout(ctx);
        row.setPadding(0,gap*2,0,gap);
        TextView[] buttons=new TextView[2];
        for(int i=0;i<2;i++){
            final int factor=i+2;
            TextView b=buttons[i]=new TextView(ctx);
            b.setGravity(Gravity.CENTER);
            b.setText(i==0?"2×  标准":"3×  实验");
            b.setContentDescription("LSFG 3.1 "+factor+" 倍");
            b.setTypeface(Typeface.DEFAULT_BOLD);
            b.setTextSize(14);
            b.setMinHeight(Math.round(42*density));
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-2,1);
            if(i>0)lp.leftMargin=gap;
            row.addView(b,lp);
            b.setOnClickListener(v->{
                if(ProjectionService.sharing==2 || LsfgSettings.multiplier(ctx)==factor)return;
                LsfgSettings.setMultiplier(ctx,factor);
                paint(buttons,factor,2*gap);
                SessionLog.event("RATE_REQUEST multiplier="+factor+" running="+(ProjectionService.sharing==3));
                if(ProjectionService.sharing==3)restart.run();
                else {title.setText("LSFG 3.1 · "+factor+"× · 待启动");restart.run();}
            });
        }
        paint(buttons,LsfgSettings.multiplier(ctx),2*gap);
        body.addView(row,-1,-2);
        Presets.row(body,ctx,()->paint(buttons,2,2*gap));
    }
    private static void paint(TextView[] buttons,int n,int radius){
        for(int i=0;i<2;i++){
            boolean active=i+2==n;
            TextView b=buttons[i];
            b.setSelected(active);
            b.setTextColor(active?Ink.BG:Ink.TEXT);
            b.setBackground(Ink.shape(active?Ink.accent:Ink.CARD,radius,active?0:Ink.LINE));
        }
    }
}
