package cn.filmflow.lab;

/** Run the same quantized input against current or previously built Cadence classes. */
public final class PacingComparison {
    public static void main(String[] args) {
        for(int hz:new int[]{60,120}){
            Cadence c=new Cadence();
            c.buffered=true;
            long last=0,worst=0,total=0;
            int measured=0;
            for(int i=0;i<1530;i++){
                long stamp=1_000_000L+Math.round(i*(double)hz/25)*1_000_000L/hz;
                c.push(stamp,Cadence.MOTION);
                long current=c.time[c.head];
                if(i>=30){
                    long err=Math.abs(current-last-40_000);
                    worst=Math.max(worst,err);
                    total+=err;measured++;
                }
                last=current;
            }
            System.out.println("25 fps at "+hz+"Hz, n="+measured+
                " source clock error us: mean="+(total/(double)measured)+" max="+worst);
        }
    }
}
