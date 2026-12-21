package cn.filmflow.lab;
final class WarmKey {
    final int x,y,flow,mult;
    final boolean four;
    WarmKey(int x,int y,int flow,int mult){this(x,y,flow,mult,false);}
    WarmKey(int x,int y,int flow,int mult,boolean four){
        this.four=four;
        this.x=x;this.y=y;this.flow=flow;this.mult=mult;
    }
    boolean matches(int w,int h,int percent,int factor){
        return x==w&&y==h&&flow==percent&&mult==factor;
    }
    boolean matchesEngine(WarmKey other){
        return other!=null&&four==other.four&&matches(other.x,other.y,other.flow,other.mult);
    }
    public String toString(){return (four?"4.0 ":"3.1 ")+x+"x"+y+" flow="+flow+" mult="+mult;}
}
