package cn.filmflow.lab;

/** One instance per owning thread. No allocations on the per-frame path. */
final class DiagWindow {
    private final int[] bins=new int[501];
    private long total;
    private int n,peak,slow;
    void add(long us){
        if(us<0)return;
        int v=(int)Math.min(Integer.MAX_VALUE,us);
        bins[(int)Math.min(500,(us/1000)+((us%1000)>0?1:0))]++;
        n++;total+=v;if(v>peak)peak=v;if(v>40000)slow++;
    }
    int p95(){
        if(n==0)return -1;
        int rank=n-n/20;
        for(int i=0;i<bins.length;i++)if((rank-=bins[i])<=0)return i;
        return 500;
    }
    String take(String name){
        String line=" "+name+"N="+n+" "+name+"AvgUs="+(n==0?-1:total/n)+
            " "+name+"P95ms="+p95()+" "+name+"MaxUs="+peak+" "+name+"Over40="+slow;
        reset();return line;
    }
    void reset(){java.util.Arrays.fill(bins,0);total=0;n=peak=slow=0;}
    static int rate(int count,long us){return us<=0?0:(int)Math.round(count*1000000.0/us);}
}
