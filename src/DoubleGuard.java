package cn.filmflow.lab;
final class DoubleGuard {
    private int width,height,level=75,bad;
    int flow(int w,int h,int requested,int factor,boolean enabled){
        if(!enabled||requested<=50||factor!=2)return requested;
        return w==width&&h==height?Math.min(level,requested):requested;
    }
    static long buffer(int factor,boolean four,int w,int h,int percent,boolean split){
        if(split&&factor==2&&percent==60)return 100000L;
        return Cadence.bufferFor(factor,four,w,h,percent);
    }
    static boolean swapped(int a,int b,int x,int y){
        return a!=b && a>0 && b>0 && a==y && b==x;
    }
    void reset(){bad=0;}
    int sample(int w,int h,int current,int win,long interval,long job,int published,int hits,int misses,int output){
        boolean valid=win>1 && interval>=800000 && interval<=1400000 && published>=10;
        boolean late=job>=38000 && output<38 && misses>=5 && hits*1000000L<interval*published*.70;
        if(!valid||!late||current<=50){bad=0;return current;}
        if(++bad<4)return current;
        return reduce(w,h,current);
    }
    int reduce(int w,int h,int current){
        bad=0;width=w;height=h;
        return level=current>60?60:50;
    }
}
