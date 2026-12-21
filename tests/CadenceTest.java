package cn.filmflow.lab;
import java.nio.ByteBuffer;
public class CadenceTest {
    static void frameSlots(){
        FrameSlots q=new FrameSlots();
        int held=q.reserve();
        q.publish(held,1234);
        assert q.acquire(1235)==-1;
        assert q.acquire(1234)==held;
        for(int i=0;i<12;i++){
            int idx=q.reserve();
            assert idx!=held;
            q.publish(idx,2000+i);
        }
        q.release(99);
        assert q.acquire(1234)==-1;
        boolean recycled=false;
        for(int i=0;i<3;i++){
            int idx=q.reserve();
            long fence=q.takeFence(idx);
            assert fence==(idx==held ? 99:0);
            assert q.takeFence(idx)==0;
            recycled|=idx==held;
        }
        assert recycled && q.acquire(2011)==-1;
        assert q.takeExpired()==12 && q.takeExpired()==0;
        int paused=q.reserve();q.publish(paused,3010);
        assert q.acquire(3010)==paused;
        q.release(333);
        q.publish(q.reserve(),3020);
        q.invalidate();
        assert q.acquire(3020)==-1 && q.takeExpired()==0;
        assert q.takeFence(paused)==333 && q.takeFence(paused)==0;
        FrameSlots missed=new FrameSlots();
        int slow=missed.reserve(),later=missed.reserve();
        missed.publish(slow,100);missed.publish(later,200);
        assert missed.acquire(200)==later;missed.release(0);
        missed.reserve();missed.reserve();
        assert missed.takeExpired()==1 && missed.takeSuperseded()==1 && missed.takeSuperseded()==0;
        System.out.println("Shared frames: lease, stale tag and one-time fence transfer OK");
    }
    // Simulate the same varying worker completion times at two playout delays.
    // GPU bursts alternate with idle capacity. Completion times include queueing.
    static int burstMovie(long delay){
        Cadence c=new Cadence();c.buffered=true;c.delayUs=delay;
        long[] ready=new long[Cadence.COUNT];
        int src=0,used=0;
        long worker=0,last=-1;
        for(int i=0;i<3660;i++){
            long now=1000000L+Math.round(i*1e6/60);
            long stamp=1000000L+40000L*src;
            if(now>=stamp+(src%5==3?22000:4000)){
                c.push(stamp,Cadence.MOTION);
                worker=Math.max(worker,now)+(src%8<3?46000:34000);
                ready[c.head]=worker;
                src++;
            }
            if(!c.sample(now,2,60))continue;
            long pts=c.time[c.a]+Math.round(c.mix*(c.time[c.b]-c.time[c.a]));
            assert pts>=last;
            if(pts==last)continue;
            if(c.mix!=0){
                if(ready[c.b]>now)continue;
                if(i>=60)used++;
            }
            last=pts;
        }
        return used;
    }
    // Feed identical synthetic 25 fps inputs into both presentation delays.
    // Keep the real 3-slot lease protocol: reserve before computing, publish
    // only at completion. The worker takes 33-37 ms, classification 4-31 ms.
    static int nativeMovie(long delay){
        Cadence c=new Cadence(); c.buffered=true;c.delayUs=delay;c.steadyDouble=true;
        FrameSlots slots=new FrameSlots();
        long last=-1,done=0,writingEnd=0;int writing=-1,src=0,used=0;
        for(int ms=0;ms<61_000;ms++){
            long now=1_000_000L+ms*1000L;
            if(writing>=0 && now>=done){
                slots.publish(writing,FrameSlots.key(writingEnd,1));writing=-1;
            }
            long stamp=1_000_000L+src*40_000L;
            long inputDelay=4000L+(src*13%28)*1000L;
            if(now>=stamp+inputDelay && writing<0){
                c.reserveInput();
                assert c.push(stamp,src==0?Cadence.COPY:Cadence.MOTION);
                if(src>0){
                    writingEnd=c.time[c.head];
                    writing=slots.reserve();
                    done=now+33_000+(src%5)*1000;
                }
                src++;
            }
            int hz=ms/5000%2==0?60:120;
            if(ms*hz/1000==(ms-1)*hz/1000 || !c.sample(now,2,hz))continue;
            long shown=c.time[c.a]+Math.round(c.mix*(c.time[c.b]-c.time[c.a]));
            assert shown>=last;
            if(shown==last)continue;
            if(c.mix!=0){
                if(slots.acquire(FrameSlots.key(c.time[c.b],1))<0)continue;
                if(ms>=1000)used++;
                slots.release(0);
            }
            last=shown;
        }
        return used;
    }
    static void phases(){
        for(int m=2;m<=3;m++){
            FrameSlots bank=new FrameSlots(m-1);
            Cadence c=new Cadence();c.buffered=true;c.delayUs=Cadence.bufferFor(m);
            assert c.limitQueue(m)==(m>2);
            long last=-1;
            int[] hits=new int[m];
            for(int tick=0;tick<120*11;tick++){
                long now=1000000L+Math.round(tick*1e6/120.);
                int frame=(int)((now-1000000)/40000);
                long src=1000000+frame*40000L;
                if(c.push(src,Cadence.MOTION) && c.count>1){
                    int[] indices=new int[m-1];
                    for(int i=0;i<indices.length;i++)indices[i]=bank.reserve();
                    bank.publishPair(indices,src);
                }
                assert c.sample(now,m,120);
                long pts=c.time[c.a]+Math.round(c.mix*(c.time[c.b]-c.time[c.a]));
                if(pts==last)continue;
                assert pts>last;
                last=pts;
                int phase=Math.round(c.mix*m);
                if(phase>0){
                    long key=FrameSlots.key(c.time[c.b],phase);
                    assert bank.acquire(key)>=0;
                    bank.release(0);
                    assert bank.acquire(key)==-1;
                }
                if(tick>=120)hits[phase]++;
            }
            assert bank.takeExpired()==0;
            for(int count:hits)assert count==250:java.util.Arrays.toString(hits);
            System.out.println(m+"x phases at 120Hz, 10s "+java.util.Arrays.toString(hits));
        }
        for(int hz:new int[]{60,120}){ int m=2;
            FrameSlots bank=new FrameSlots(m-1);
            Cadence c=new Cadence();c.buffered=true;c.delayUs=DoubleGuard.buffer(m,false,2400,1504,60,true);
            assert c.limitQueue(m)==(m>2);
            long last=-1;
            int[] hits=new int[m];
            for(int tick=0;tick<hz*11;tick++){
                long now=1000000L+Math.round(tick*1e6/hz);
                int frame=(int)((now-1000000)/40000);
                long src=1000000+frame*40000L;
                if(c.push(src,Cadence.MOTION) && c.count>1){
                    int[] indices=new int[m-1];
                    for(int i=0;i<indices.length;i++)indices[i]=bank.reserve();
                    bank.publishPair(indices,src);
                }
                assert c.sample(now,m,hz);
                long pts=c.time[c.a]+Math.round(c.mix*(c.time[c.b]-c.time[c.a]));
                if(pts==last)continue;
                assert pts>last;
                last=pts;
                int phase=Math.round(c.mix*m);
                if(phase>0){
                    long key=FrameSlots.key(c.time[c.b],phase);
                    assert bank.acquire(key)>=0;
                    bank.release(0);
                    assert bank.acquire(key)==-1;
                }
                if(tick>=hz)hits[phase]++;
            }
            assert bank.takeExpired()==0;
            for(int count:hits)assert count==250:java.util.Arrays.toString(hits);
            System.out.println(m+"x phases at "+hz+"Hz 100ms, 10s "+java.util.Arrays.toString(hits));
        }
        Cadence high=new Cadence();high.buffered=true;
        for(int i=0;i<24;i++)high.push(1_000_000+i*27778L,Cadence.MOTION);
        assert high.limitQueue(2);
        for(int i=0;i<24;i++)high.push(1_670_000+i*40000L,Cadence.MOTION);
        assert !high.limitQueue(2);
    }
    static long outage(int hz,int gap,boolean space){
        Cadence c=new Cadence();c.buffered=true;c.steadyDouble=true;c.delayUs=100000;
        long base=2000000;
        for(int i=30;i>=0;i--)c.push(base-i*40000,Cadence.MOTION);
        long prev=-1,last=0,worst=0,received=base;
        int resumed=0;
        for(int i=0;i<hz/2;i++){
            long now=base+Math.round(i*1e6/hz);
            long next=base+gap+resumed*40000L;
            if(now>=next+8000){
                received=next;
                c.push(next,Cadence.MOTION);
                if(resumed++==0)assert c.count==1;
            }
            assert c.sample(now,2,hz);
            long pts=c.time[c.a]+Math.round(c.mix*(c.time[c.b]-c.time[c.a]));
            if(pts==prev)continue;
            if(space && c.spaceTail(now,received,last,prev,false)){
                assert !c.spaceTail(now,received,last,prev,true);
                continue;
            }
            if(last>0)worst=Math.max(worst,now-last);
            assert pts>prev;
            prev=pts;last=now;
        }
        return worst;
    }
    static void recoveredSpanTest(){
        for(int hz:new int[]{60,120,165})for(int gap:new int[]{150623,166402,207000})
        for(int dt:new int[]{67000,79000,86000,90000,91000,104000})
        for(int kind:new int[]{Cadence.MOTION,Cadence.COPY}){
            Cadence c=new Cadence();c.buffered=c.steadyDouble=true;c.delayUs=100000;
            long t=1000000;
            for(int i=0;i<30;i++)c.push(t+=40000,Cadence.MOTION);
            t+=gap;c.push(t,Cadence.MOTION);
            long first=c.time[c.head];
            c.push(t+dt,kind);
            assert c.time[c.head]-first==dt+30000;
            boolean used=false;
            long last=first;
            for(int tick=0;tick<hz/3;tick++){
                long elapsed=Math.round(tick*1e6/hz);
                if(elapsed<dt+34000)continue;
                assert c.sample(t+elapsed,2,hz);
                long pts=c.time[c.a]+Math.round(c.mix*c.pairDisplayUs());
                assert pts>=last;
                if(c.mix>0){
                    assert c.pairCaptureUs()==dt && c.pairDisplayUs()>90000;
                    used=true;
                }
                last=pts;
            }
            assert used==(kind==Cadence.MOTION && dt<=90000);
            assert last==c.time[c.head];
        }
        System.out.println("Recovered pairs: raw time, delayed GPU, cuts and long gaps OK");
    }
    static void copyOutage(){
        for(int gap:new int[]{166327,167138,184476}){
            for(int kind:new int[]{Cadence.COPY,Cadence.MOTION}){
                Cadence c=new Cadence();c.buffered=c.steadyDouble=true;c.delayUs=100000;
                long t=1000000;
                for(int i=0;i<40;i++)c.push(t+=40000,Cadence.MOTION);
                assert c.film25();
                t+=gap;c.push(t,Cadence.COPY);
                assert c.count==1 && c.historyOnly() && !c.film25() && c.coasting();
                long first=c.time[c.head];
                assert c.sample(t,2,60) && c.mix==0;
                c.push(t+16384,kind);
                assert c.sample(t+66667,2,60);
                assert c.tryResumePair(first,50000)==(kind==Cadence.MOTION);
                if(kind==Cadence.COPY)assert c.mix==0 && c.historyOnly();
                for(int j=2;j<=55;j++)c.push(t+j*33333L,Cadence.MOTION);
                assert !c.coasting() && !c.film25();
                c.clear();assert !c.coasting();
            }
        }
        System.out.println("Post-gap COPY: safe first pair, consecutive cut and 30fps unlock OK");
    }
    static void earlyPairTest(){
        copyOutage();
        recoveredSpanTest();
        for(int gap:new int[]{150623,165273,166047}){
            for(int kind:new int[]{Cadence.COPY,Cadence.MOTION}){
                Cadence c=new Cadence();c.buffered=c.steadyDouble=true;c.delayUs=100000;
                long t=1000000;
                for(int i=0;i<30;i++)c.push(t+=40000,Cadence.MOTION);
                t+=gap;c.push(t,Cadence.MOTION);
                long first=c.time[c.head];
                assert c.count==1;
                c.push(t+40000,kind);
                assert c.sample(t+50000,2,60);
                assert !c.tryResumePair(first,47000);
                if(kind==Cadence.COPY){assert !c.tryResumePair(first,50000);continue;}
                assert c.tryResumePair(first,50000) && c.mix==.5f;
                long mid=first+Math.round(.5f*(c.time[c.b]-first));
                assert c.sample(t+66667,2,60) && !c.earlyPair;
                assert !c.tryResumePair(mid,50000);
                assert c.tryResumePair(first,66667);
                assert c.sample(t+85000,2,60) && c.mix==.5f && !c.earlyPair;
                assert c.sample(t+110000,2,60) && c.time[c.a]>mid;
            }
        }
        System.out.println("Recovery midpoint: retry, cut and single use OK");
    }
    static void shortHoldTest(){
        for(int hz:new int[]{60,120,165})for(int gap:new int[]{86000,90000,91000,99000,110000})
        for(int kind:new int[]{Cadence.COPY,Cadence.MOTION}){
            Cadence c=new Cadence();c.buffered=c.steadyDouble=true;c.delayUs=100000;
            long t=1000000;
            for(int i=0;i<30;i++)c.push(t+=40000,Cadence.MOTION);
            c.push(t+gap,kind);
            boolean skip=gap>90000 || kind==Cadence.COPY;
            assert c.historyOnly()==skip;
            long end=c.time[c.head],prev=t;
            boolean early=false;
            for(int i=0;i<hz/4;i++){
                long now=t+Math.round(i*1e6/hz);
                if(now<t+gap+33000)continue;
                assert c.sample(now,2,hz);
                long pts=c.time[c.a]+Math.round(c.mix*c.pairDisplayUs());
                assert pts>=prev;
                if(skip)assert c.mix==0;
                if(c.earlyOriginal){
                    assert now>=end+65000 && pts==end;
                    early=true;
                }
                prev=pts;
            }
            assert early==(gap>90000 && kind==Cadence.MOTION);
            assert prev==end;
            c.push(t+gap+40000,Cadence.MOTION);
            assert !c.historyOnly();
        }
        System.out.println("Short holds: real frames only, monotonic, cut guard, next pair OK");
    }
    static void advancedTailTest(){
        shortHoldTest();
        Cadence c=new Cadence();c.buffered=c.steadyDouble=true;c.delayUs=100000;
        long base=2000000;
        for(int i=30;i>0;i--)c.push(base-i*40000,Cadence.MOTION);
        long received=base+22000;
        c.push(received,Cadence.MOTION);
        long mid=base-40000+Math.round(.5f*(c.time[c.head]-base+40000));
        long now=received+73000;
        assert c.sample(now,2,60) && c.a==c.head;
        assert c.spaceTail(now,received,now-20000,mid,false);
        assert !c.spaceTail(now,received,now-20000,mid,true);
        assert !c.spaceTail(now,received,now-55000,mid,false);
        assert !c.spaceTail(now,now-60000,now-20000,mid,false);
        assert !c.spaceTail(now,received,now-20000,c.time[c.head],false);
        c.steadyDouble=false;
        assert !c.spaceTail(now,received,now-20000,mid,false);
        System.out.println("Phase-advanced original: 73 ms input age and queued input guard OK");
    }
    static void tailRetryTest(){
        advancedTailTest();
        for(int kind:new int[]{Cadence.COPY,Cadence.MOTION}){
            Cadence c=new Cadence();c.buffered=c.steadyDouble=true;c.delayUs=100000;
            long base=2000000;
            for(int i=30;i>0;i--)c.push(base-i*40000,Cadence.MOTION);
            c.push(base,kind);
            long now=base+100000,previous=base-40000;
            assert c.sample(now,2,60);
            assert !c.canRetryTail(now,base,previous,true);
            assert !c.canRetryTail(now,base,base-20000,false);
            assert !c.canRetryTail(now+17000,base,previous,false);
            if(kind==Cadence.COPY){assert !c.canRetryTail(now,base,previous,false);continue;}
            assert c.canRetryTail(now,base,previous,false);
            assert c.a==c.head && c.mix==0;
            c.selectTailMidpoint();
            assert c.mix==.5f && c.pairDisplayUs()==40000;
            assert c.sample(now+16667,2,60);
            assert !c.spaceTail(now+16667,base,now,base-20000,true);
            assert !c.spaceTail(now+50000,base,now,base-20000,false);
        }
        System.out.println("60Hz tail retry and cut guard OK");
    }
    static void outageTest(){
        tailRetryTest();
        earlyPairTest();
        for(int hz:new int[]{60,120}){
            long a=0,b=0;
            for(int gap:new int[]{164000,165000,166000,180000,181000,182000,185000,187000,198000,199000}){
                long before=outage(hz,gap,false),after=outage(hz,gap,true);
                assert after<=before;
                a=Math.max(a,before);b=Math.max(b,after);
            }
            assert b<a;
            System.out.println("Outage "+hz+"Hz simulated tail spacing off/on "+a+"/"+b+" us OK");
        }
    }
    // Synthetic bursts, not a replay: the logs contain one-second maxima only.
    static void offlineJitter(){
        Cadence c=new Cadence();c.buffered=c.steadyDouble=true;c.delayUs=100000;
        int[] offsets={-22000,22000,-6000,-17000,18000,-11000,12000,-14000,16000,
            -7000,23000,-3000,-19000,18000,-10000,2000,-17000,22000,-6000,
            15000,-8000,12000,-13000};
        int lock=0,uneven=0;
        long prev=0,last=0,worst=0;
        for(int i=0;i<1550;i++){
            long t=1000000+40000L*i+offsets[i%offsets.length];
            c.push(t,Cadence.MOTION);
            long pts=c.time[c.head];
            if(i>=50){
                if(c.film25())lock++;
                long error=Math.abs(pts-prev-40000);
                if(error>4000)uneven++;
                worst=Math.max(worst,error);
            }
            prev=pts;last=t;
        }
        System.out.println("Offline jitter locked="+lock+"/1500 uneven="+uneven+" maxErrorUs="+worst);
        assert lock>=1450 && uneven==0 && worst<=1500;
        for(int i=1;i<=90;i++)c.push(last+41667L*i+offsets[i%offsets.length],Cadence.MOTION);
        assert !c.film25();
        c.clear();
        for(int i=0;i<200;i++){
            c.push(1000000L+41708L*i+offsets[i%offsets.length],Cadence.MOTION);
            if(i>40)assert !c.film25();
        }
        c.push(13000000L,Cadence.COPY);
        assert c.count==1 && !c.film25() && c.historyOnly();
        assert c.sample(13000000L,2,60) && c.mix==0;
    }
    static void tabletJitter(){
        offlineJitter();
        for(boolean enhanced:new boolean[]{false,true}){
            Cadence c=new Cadence();c.buffered=true;c.steadyDouble=enhanced;c.delayUs=100000;
            long t=1000000;
            for(int i=0;i<40;i++)c.push(t+=40000,Cadence.MOTION);
            long prior=c.time[c.head];
            c.push(t+=77000,Cadence.MOTION);
            long delayed=c.time[c.head];
            c.push(t+=9000,Cadence.MOTION);
            long next=c.time[c.head]-delayed;
            System.out.println("Tablet jitter steady="+enhanced+" intervals="+(delayed-prior)+","+next);
            if(enhanced)assert delayed-prior<=44000 && next>=36000;
            for(int gap:new int[]{157000,165000,183000,195000,204000,221000}){
                for(int i=0;i<30;i++)c.push(t+=40000,Cadence.MOTION);
                c.push(t+=gap,Cadence.MOTION);
                assert c.count==1 && c.sample(t,2,120) && c.mix==0;
                long prev=c.time[c.head];
                for(int i=0;i<6;i++){
                    c.push(t+=40000,Cadence.MOTION);
                    long interval=c.time[c.head]-prev;
                    assert interval>=36000 && interval<=46000;
                    prev=c.time[c.head];
                }
                assert prev==t;
            }
        }
        System.out.println("Tablet burst, discontinuity and return to nominal delay OK");
    }
    static void filmRateTest(){
        Cadence c=new Cadence();c.buffered=true;
        int locked=0;
        long worst=0,prior=0;
        for(int i=0;i<250;i++){
            long frame=1_000_000L+Math.round(i*2.4)*1_000_000L/60;
            c.push(frame,Cadence.MOTION);
            if(i>=30){
                if(c.film25())locked++;
                worst=Math.max(worst,Math.abs(c.time[c.head]-prior-40_000));
            }
            prior=c.time[c.head];
        }
        assert locked==220 && worst<400:"locked="+locked+" worst="+worst;
        long last=prior;
        for(int i=1;i<=80;i++)c.push(last+Math.round(i*2.5)*1_000_000L/60,Cadence.MOTION);
        assert !c.film25();
        c.clear();
        assert !c.film25();
        System.out.println("25 fps at 60 Hz: max interval error us="+worst+"; 24 fps unlock OK");
    }
    static void bufferedMovie(){
        // Alternate 60/120 Hz and deliver the source with occasional
        // 66.7 ms gaps. Model variable 12-31 ms GPU work plus capture delay.
        Cadence c=new Cadence();c.buffered=true;
        long[] ready=new long[Cadence.COUNT];
        long last=-1,drawAt=0,worst=0,worker=0;
        int src=0,count=0,mids=0,late=0;
        for(int sec=0;sec<61;sec++){
            int hz=(sec/5)%2==0?60:120;
            for(int i=0;i<hz;i++){
                long now=1000000L+sec*1000000L+Math.round(i*1e6/hz);
                long arrival=1000000L+src*40000L+(src%13==6?16000:0);
                if(now>=arrival){
                    c.push(now,Cadence.MOTION);
                    worker=Math.max(now+4500,worker)+12000+((src*3761)%19000);
                    ready[c.head]=worker;
                    src++;
                }
                assert c.sample(now,2,hz);
                long shown=c.time[c.a]+Math.round(c.mix*(c.time[c.b]-c.time[c.a]));
                assert shown>=last;
                if(shown==last)continue;
                if(c.mix!=0 && ready[c.b]>now){late++;continue;}
                if(sec>0){
                    if(drawAt!=0)worst=Math.max(worst,now-drawAt);
                    drawAt=now;count++;
                    if(c.mix==.5f)mids++;
                }
                last=shown;
            }
        }
        System.out.println("Buffered 25fps model in 60s: frames="+count+" midpoints="+mids+" late polls="+late+" maxGapUs="+worst);
        assert count>=2960 && count<=3002 && mids>=1460;
        assert worst<=50001;
        c.push(63000000,Cadence.COPY);
        assert c.sample(63000000,2,60) && c.mix==0 && c.count==1;
    }
    static void lowMotion(){
        int n=64*36;
        Cadence.Probe probe=new Cadence.Probe(n);
        ByteBuffer rgba=ByteBuffer.allocate(n*4);
        for(int i=0;i<n;i++)rgba.put(i*4,(byte)100);
        assert probe.compare(rgba)==Cadence.COPY;
        // A repeated drawing with quantization noise and two unrelated hot
        // pixels straddling the row boundary must not look like movement.
        for(int i=0;i<n;i++)rgba.put(i*4,(byte)(98+i%5));
        rgba.put(63*4,(byte)200);rgba.put(64*4,(byte)200);
        assert probe.compare(rgba)==Cadence.NONE;
        for(int i=0;i<n;i++)rgba.put(i*4,(byte)100);
        // A subtle 2x2 patch in a nearly stationary animation. A capture
        // source sending the same frame four times still gives 25 changes/s.
        Cadence clock=new Cadence();
        int accepted=0;
        for(int tick=0;tick<100;tick++){
            int frame=tick/4;
            for(int i:new int[]{540,541,604,605})rgba.put(i*4,(byte)(104+4*frame));
            int kind=probe.compare(rgba);
            assert kind==(tick%4==0?Cadence.MOTION:Cadence.NONE);
            if(clock.push(1_000_000L+tick*10_000L,kind))accepted++;
        }
        assert accepted==25 && clock.period==40_000;
        rgba.put(80*4,(byte)140);rgba.put(144*4,(byte)125);
        assert probe.compare(rgba)==Cadence.MOTION;
        assert probe.compare(rgba)==Cadence.NONE;
        // After a hold, a real scene cut should still bypass interpolation.
        for(int i=0;i<n;i++)rgba.put(i*4,(byte)10);
        assert probe.compare(rgba)==Cadence.COPY;
        System.out.println("100 captures of 25 low-motion frames: "+accepted+" accepted");
    }
    static void changingRefresh(){
        Cadence clock=new Cadence();
        FramePacer pacer=new FramePacer();
        long last=-1,lastWhen=0,worst=0;
        int changes=0,mid=0,src=-1;
        // Quantise source delivery to the refresh cycle and switch 60/120 Hz
        // every five seconds. Fixed 2x must not track the panel as an FPS target.
        for(int sec=0;sec<60;sec++){
            int hz=(sec/5)%2==0?60:120;
            for(int i=0;i<hz;i++){
                long ns=1_000_000_000L+sec*1_000_000_000L+Math.round(i*1e9/hz);
                if(!pacer.due(ns,ns+16_666_667,hz,true,144))continue;
                int frame=sec*25+i*25/hz;
                if(frame!=src)clock.push(ns/1000,Cadence.MOTION);
                src=frame;
                assert clock.sample(pacer.sampleUs,2,hz);
                long pts=clock.time[clock.a]+Math.round(clock.mix*(clock.time[clock.b]-clock.time[clock.a]));
                assert pts>=last;
                if(pts!=last && sec>=1){
                    if(lastWhen!=0)worst=Math.max(worst,ns-lastWhen);
                    changes++;
                    if(clock.mix==.5f)mid++;
                    lastWhen=ns;
                }
                last=pts;
            }
        }
        System.out.println("25 fps at alternating 60/120 Hz, 59 s: outputs="+changes+" midpoint="+mid+" maxGapNs="+worst);
        assert changes>=59*49 && changes<=59*50+1;
        assert mid>=59*24 && mid<=59*25+1;
        assert worst<42000000L;
    }
    static void checkMode(int multiplier,int cap){
        Cadence c=new Cadence();
        long last=-1;
        int count=0,src=-1;
        for(int i=0;i<cap*20;i++){
            long now=1_000_000+Math.round(i*1e6/cap);
            int frame=(int)((now-1_000_000)/40000);
            if(src!=frame){
                c.push(1_000_000+frame*40_000L,Cadence.MOTION);
                src=frame;
            }
            assert c.sample(now,multiplier,cap);
            long pts=c.time[c.a]+Math.round(c.mix*(c.time[c.b]-c.time[c.a]));
            if(multiplier!=0)assert Math.abs(c.mix*multiplier-Math.round(c.mix*multiplier))<.001;
            assert pts>=last;
            if(pts!=last && i>=cap)count++;
            last=pts;
        }
        int expected=multiplier==0?cap:Math.min(cap,multiplier*25);
        System.out.println("25 fps, multiplier="+multiplier+" cap="+cap+" -> "+count/19.0);
        assert Math.abs(count-19*expected)<=1;
    }
    public static void main(String[] args){
        frameSlots();
        boolean rejected=false;
        try{new FrameSlots(3);}catch(IllegalArgumentException ok){rejected=true;}
        assert rejected;
        phases();
        filmRateTest();
        tabletJitter();
        outageTest();
        bufferedMovie();
        Cadence ring=new Cadence();ring.buffered=true;
        for(int i=0;i<Cadence.COUNT;i++)ring.push(1000000L+i*40000L,Cadence.MOTION);
        int reserved=ring.reserveInput();
        assert reserved==0 && ring.reserveInput()==reserved && ring.count==Cadence.COUNT-1;
        assert ring.sample(1000000,2,60) && ring.a!=reserved && ring.b!=reserved;
        assert !ring.staleProbe(50001,1,false) && !ring.staleProbe(40000,1,true);
        assert ring.staleProbe(50001,1,true);
        int shortBuffer=burstMovie(Cadence.bufferFor(2)),longBuffer=burstMovie(Cadence.bufferFor(3));
        System.out.println("Burst simulation: adopted midpoints at 80/120 ms "+shortBuffer+" / "+longBuffer);
        assert longBuffer>shortBuffer && longBuffer>=1470 && longBuffer<=1501;
        long nativeDelay=Cadence.bufferFor(2,true,2400,1504,75);
        assert nativeDelay==100000 && nativeDelay==Cadence.bufferFor(2,true,1504,2400,75);
        assert Cadence.bufferFor(2,true,1722,1080,75)==80000;
        assert Cadence.bufferFor(2,true,2400,1504,50)==80000;
        assert Cadence.bufferFor(2,false,2400,1504,75)==80000;
        int before=nativeMovie(80000),after=nativeMovie(nativeDelay);
        System.out.println("Native 25fps model, 80/100 ms: "+before+" / "+after+" midpoints in 60s");
        assert after>=1490 && after<=1501 && after>before;
        lowMotion();
        changingRefresh();
        for(int m:new int[]{0,2,3})for(int cap:new int[]{30,50,60,120})checkMode(m,cap);
        for(double fps:new double[]{24000./1001,24,25,30000./1001,30,60}){
            Cadence c=new Cadence();
            int prev=-1,interpolated=0;
            long last=0;
            for(int i=0;i<3600;i++){
                long t=1_000_000+Math.round(i*1e6/60);
                int frame=(int)Math.floor(i*fps/60);
                c.push(t,frame==prev?Cadence.NONE:Cadence.MOTION);prev=frame;
                assert c.sample(t);
                assert c.mix>=0 && c.mix<=1;
                long play=c.time[c.a]+Math.round(c.mix*(c.time[c.b]-c.time[c.a]));
                assert play>=last && play<=t;
                last=play;
                if(c.mix>0)interpolated++;
            }
            System.out.println(fps+" fps: "+interpolated+" interpolation submissions / 3600");
            if(fps<31)assert interpolated>1300;else assert interpolated<30;
        }
        // A 50 Hz display should present original and halfway frames alternately.
        Cadence film=new Cadence();
        for(int i=0;i<500;i++){
            long t=1_000_000+i*20_000L;
            if(i%2==0)film.push(t,Cadence.MOTION);
            assert film.sample(t);
            if(i>=4)assert Math.abs(film.mix-(i%2==0?.5f:0f))<.001;
        }
        Cadence c=new Cadence();
        assert !c.sample(0);
        c.push(1000000,1);c.push(1040000,1);c.sample(1070000);
        assert c.mix==0 && c.a==0;
        assert !c.push(1040000,2);
        int expected=c.next();
        c.push(1300000,2);c.sample(1300000);
        assert c.a==expected && c.b==expected && c.count==1;
        Cadence.Probe p=new Cadence.Probe(100);
        ByteBuffer data=ByteBuffer.allocate(400);
        assert p.compare(data)==1;
        assert p.compare(data)==0;
        for(int i=0;i<10;i++)data.put(i*4,(byte)80);
        assert p.compare(data)==2;
        for(int i=0;i<100;i++)data.put(i*4,(byte)200);
        assert p.compare(data)==1;
        Cadence.Probe face=new Cadence.Probe(64*36);
        ByteBuffer crop=ByteBuffer.allocate(64*36*4);
        assert face.compare(crop)==Cadence.COPY;
        crop.put(4,(byte)30);
        assert face.compare(crop)==Cadence.NONE;
        for(int i=1;i<=8;i++)crop.put(i*4,(byte)30);
        assert face.compare(crop)==Cadence.MOTION;
        assert face.compare(crop)==Cadence.NONE;
        System.out.println("Cadence, repeats, cut and seek OK");
    }
}
