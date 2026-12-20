package cn.filmflow.lab;

import java.nio.ByteBuffer;

/** The centre check applies only at startup. Black frames in a film are content. */
final class FrameGuard {
    static final int W=64,H=36;
    static final int WAIT=0, READY=1, FEEDBACK=2;
    int centerMean, lit, peak, good, changes, bad;
    long firstGood;
    boolean opened;
    void clear(){
        good=changes=bad=centerMean=peak=lit=0;
        opened=false;
    }
    static final class Badge {
        final float x,y,w,h;
        final int[] rgb;
        Badge(float x,float y,float w,float h,int[] rgb){
            this.x=x;this.y=y;this.w=w;this.h=h;this.rgb=rgb;
        }
        // Normalised correlation inside the text area. Ignore the rounded corners.
        boolean matches(ByteBuffer data){
            double sumA=0,sumB=0,aa=0,bb=0,ab=0;
            int n=0;
            for(int j=5;j<H-5;j++)for(int i=7;i<W-7;i++){
                int c=rgb[(H-1-j)*W+i];
                int a=(54*((c>>16)&255)+183*((c>>8)&255)+19*(c&255))>>8;
                int b=data.get((j*W+i)*4)&255;
                sumA+=a;sumB+=b;aa+=a*a;bb+=b*b;ab+=a*b;n++;
            }
            double u=aa-sumA*sumA/n,v=bb-sumB*sumB/n;
            return u>n*100 && v>n*24 && ab-sumA*sumB/n>.72*Math.sqrt(u*v);
        }
    }
    int inspect(ByteBuffer data,long now,boolean changed){
        int sum=0;
        lit=peak=0;
        for(int y=9;y<27;y++)for(int x=10;x<54;x++){
            int l=data.get(4*(y*W+x))&255;
            sum+=l;peak=Math.max(peak,l);
            if(l>14)lit++;
        }
        centerMean=sum/(44*18);
        if(lit<(opened?4:30) || peak<(opened?17:26)){
            good=changes=0;bad++;
            return opened?READY:WAIT;
        }
        bad=0;
        if(good++==0)firstGood=now;
        if(changed)changes++;
        if(!opened && good>=3 && changes>=2 && now-firstGood>=300_000)opened=true;
        return opened?READY:WAIT;
    }
}
