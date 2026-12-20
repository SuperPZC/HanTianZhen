package cn.filmflow.lab;

/** Capture pixels and motion estimation pixels are separate budgets. */
final class CaptureSize {
    // Persisted option ID from 0.10. Not a requested pixel height.
    static final int NATIVE=1600;
    static final int MAX_PIXELS=3840*2160;
    static final int MAX_LONG=4096,MAX_SHORT=2730; // 75% motion edge <= 2048
    final int width,height;
    CaptureSize(int w,int h,int limit){
        int shortCap=limit==NATIVE?MAX_SHORT:limit;
        int longCap=limit==NATIVE?MAX_LONG:limit*16/9;
        int shortSide=Math.min(w,h),longSide=Math.max(w,h);
        long num=1,den=1;
        if(shortSide>shortCap){num=shortCap;den=shortSide;}
        if(longSide*num>longCap*den){num=longCap;den=longSide;}
        int x=(int)(w*num/den),y=(int)(h*num/den);
        if(limit==NATIVE && (long)x*y>MAX_PIXELS){
            double scale=Math.sqrt(MAX_PIXELS/((double)w*h));
            x=(int)(w*scale);y=(int)(h*scale);
        }
        width=Math.max(2,x&~1);
        height=Math.max(2,y&~1);
    }
}
