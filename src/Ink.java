package cn.filmflow.lab;

import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.content.res.ColorStateList;
import android.widget.Switch;

final class Ink {
    static final int BG=0xff101112,CARD=0xff1c1d1e,LINE=0xff413a30,GOLD=0xffebc68a,
        TEXT=0xfff7efdf,MUTED=0xffb7aea0,JADE=0xff85ceb3,RED=0xffed8877;
    static final String THEME="themeColor";
    static int accent=GOLD;
    static void load(android.content.SharedPreferences p){
        accent=p.getInt(THEME,GOLD);
    }
    static int shade(int alpha){
        return accent & 0xffffff | (alpha<<24);
    }
    static GradientDrawable shape(int color,int radius,int line){
        GradientDrawable d=new GradientDrawable();
        d.setCornerRadius(radius);d.setColor(color);
        if(line!=0)d.setStroke(1,line);
        return d;
    }
    static void tint(Switch s){
        int[][] states={{android.R.attr.state_checked},{}};
        s.setThumbTintList(new ColorStateList(states,new int[]{accent,0xffa19b92}));
        s.setTrackTintList(new ColorStateList(states,new int[]{shade(135),0xff494741}));
        s.setSplitTrack(false);
    }
    static final class Landscape extends GradientDrawable {
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        Landscape(int r){
            super(Orientation.LEFT_RIGHT,new int[]{0xff252422,0xff25221e,Color.rgb(22+Color.red(accent)/8,22+Color.green(accent)/8,22+Color.blue(accent)/8)});
            setCornerRadius(r);setStroke(1,shade(100));
        }
        public void draw(Canvas c){
            super.draw(c);
            Rect b=getBounds();float w=b.width(),h=b.height();
            c.save();c.translate(w,h);c.scale(h/110,h/110);
            p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(.8f);p.setColor(shade(154));
            c.drawCircle(-48,-68,20,p);
            for(int j=0;j<3;j++){
                Path a=new Path();a.moveTo(-206,-12);
                for(int i=0;i<=20;i++){
                    float x=-206+i*10;
                    float y=(float)(-18-(.5+.5*Math.cos((i+j*4)*.47))*(i*3.3)*(1-j*.22)+3*Math.sin(i*6.9+j));
                    a.lineTo(x,y);
                }
                p.setStyle(Paint.Style.STROKE);p.setColor(shade(120));c.drawPath(a,p);
                a.lineTo(-6,-12);a.lineTo(-206,-12);a.close();
                p.setStyle(Paint.Style.FILL);p.setColor(0x8823211e);c.drawPath(a,p);
            }
            c.restore();
        }
    }
}