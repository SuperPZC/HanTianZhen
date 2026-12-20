package cn.filmflow.lab;

// Position the visible pill against the nearest safe edge, keeping the hit box inside.
final class BadgeDock {
    int x,y,w,h,l,t,r,b;
    void place(int width,int height,float fx,float fy,int hitW,int hitH,int pw,int ph){
        w=Math.min(width,hitW);h=Math.min(height,hitH);
        int dx=width-w,dy=height-h;
        x=Math.round(dx*fx);y=Math.round(dy*fy);
        int extraX=Math.max(0,w-pw),extraY=Math.max(0,h-ph);
        l=extraX/2;t=extraY/2;
        if(Math.min(x,dx-x)<=Math.min(y,dy-y)){
            boolean left=fx<.5f;
            x=left?0:dx;l=left?0:extraX;
        }else{
            boolean top=fy<.5f;
            y=top?0:dy;t=top?0:extraY;
        }
        r=extraX-l;b=extraY-t;
    }
}
