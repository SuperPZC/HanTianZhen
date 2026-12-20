package cn.filmflow.lab;

import java.util.Arrays;

/** One producer and one presenter. Never wait on GPU work with this monitor held. */
final class FrameSlots {
    static final int SIZE=3;
    private final long[] pts,fences;
    private int next,reading=-1,expired,superseded;
    private long lastAcquired=-1;
    FrameSlots(){this(1);}
    FrameSlots(int phases){
        if(phases<1 || phases>2)throw new IllegalArgumentException("phase count");
        pts=new long[SIZE*phases];fences=new long[pts.length];
        Arrays.fill(pts,-1);
    }
    // The engine lifetime fixes the multiplier, so pair end plus ordinal
    // uniquely identifies each of its generated images.
    static long key(long end,int ordinal){
        if(ordinal<1 || ordinal>2 || end<0)throw new IllegalArgumentException("phase");
        return end*4+ordinal;
    }
    synchronized void publishPair(int[] indices,long end){
        for(int i=0;i<indices.length;i++)pts[indices[i]]=key(end,i+1);
    }
    synchronized void invalidate(){
        if(reading!=-1)throw new IllegalStateException("active presenter");
        // Keep the consumer fences until the corresponding texture is reused.
        Arrays.fill(pts,-1);
        expired=superseded=0;lastAcquired=-1;
    }
    synchronized int reserve(){
        if(next==reading)next=(next+1)%pts.length;
        int i=next; next=(next+1)%pts.length;
        if(pts[i]>=0){
            expired++;
            if(pts[i]<lastAcquired)superseded++;
        }
        pts[i]=-1;
        return i;
    }
    synchronized long takeFence(int i){
        long f=fences[i];fences[i]=0;return f;
    }
    synchronized void publish(int i,long end){pts[i]=end;}
    synchronized int takeSuperseded(){int n=superseded;superseded=0;return n;}
    synchronized int takeExpired(){int n=expired;expired=0;return n;}
    synchronized int acquire(long end){
        if(reading!=-1)throw new IllegalStateException("midpoint still in use");
        for(int i=0;i<pts.length;i++)if(pts[i]==end && end>=0){
            pts[i]=-1;
            lastAcquired=end;reading=i;return i;
        }
        return -1;
    }
    synchronized void release(long fence){
        if(reading<0)throw new IllegalStateException("no midpoint acquired");
        fences[reading]=fence;
        reading=-1;
    }
}
