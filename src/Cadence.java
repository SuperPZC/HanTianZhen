package cn.filmflow.lab;

import java.nio.ByteBuffer;

/** Clock values are monotonic microseconds from capture, never stream PTS. */
final class Cadence {
    static final int COUNT=6, NONE=0, COPY=1, MOTION=2;
    final long[] time=new long[COUNT];
    final boolean[] jump=new boolean[COUNT];
    int head=-1, count, a,b;
    float mix;
    long period=40_000, lastTarget, lastCapture;
    // Only the asynchronous LSFG mode has a separate compute pipeline.
    boolean buffered,steadyDouble;
    private int recovery;
    private long resumePts=-1;
    private int coast;
    // Preserve only the rate estimate through a short outage, never history.
    // Keep this provisional state separate from measured film25() confidence.
    boolean coasting(){return steady() && coast>0 && !film25() && period>=37000 && period<=43000;}
    boolean earlyPair,earlyOriginal;
    boolean historyOnly(){
        return count<=1 || jump[head] || (steady() && !safePair((head+COUNT-1)%COUNT,head));
    }
    // Recovery can advance presentation by 30 ms. That offset is not a
    // capture gap. Use original timestamps for motion eligibility, and keep
    // a hard bound on display span even when the capture interval is valid.
    private boolean safePair(int from,int to){
        long span=time[to]-time[from];
        if(!steady())return span<=90000;
        long raw=source[to]-source[from];
        return raw>0 && raw<=90000 && span>0 && span<=120000;
    }
    long pairCaptureUs(){return source[b]-source[a];}
    long pairDisplayUs(){return time[b]-time[a];}
    // Query only the first pair after a short outage. Never interpolate across it.
    boolean tryResumePair(long previous,long heldUs){
        if(!steady() || resumePts<0 || previous!=resumePts || heldUs<48000
            || count<2 || mix!=0 || time[a]!=resumePts || a==head)return false;
        int next=(a+1)%COUNT;
        long span=time[next]-resumePts;
        if(jump[next] || span<30000 || !safePair(a,next))return false;
        b=next;mix=.5f;earlyPair=true;
        return true;
    }
    // At 60 Hz a late GPU publication can miss the only eligible refresh.
    // Peek once more before displaying the final original during starvation.
    boolean canRetryTail(long now,long received,long previous,boolean waiting){
        if(!steady() || waiting || count<2 || a!=head || b!=head || jump[head]
            || now-received<85000 || now-lastCapture>114000 || period<37000 || period>43000)return false;
        int older=(head+COUNT-1)%COUNT;
        return previous==time[older] && safePair(older,head);
    }
    void selectTailMidpoint(){a=(head+COUNT-1)%COUNT;b=head;mix=.5f;}
    // At the tail of a genuine capture outage, space the final real image
    // away from the last midpoint. Never hold a frame with fresh input queued.
    boolean spaceTail(long now,long received,long presented,long previous,boolean waiting){
        if(!steady() || waiting || count<2 || a!=head || b!=head || jump[head]
            || period<37000 || period>43000 || now-presented>=55000
            || now-lastCapture>=140000)return false;
        // When phase correction advanced this original, the final display
        // opportunity can occur before the normal 85 ms starvation check.
        // Use actual input age as a floor; any queued capture cancels the hold.
        long advance=Math.max(0,lastCapture-time[head]);
        if(now-received<85000-Math.min(20000,advance))return false;
        long older=time[(head+COUNT-1)%COUNT];
        return previous>older && previous<time[head];
    }
    private boolean steady(){return buffered && steadyDouble && delayUs>=100_000;}
    static final long PLAYOUT_US=80_000;
    // Leave more time for a multi-output Vulkan batch.
    long delayUs=PLAYOUT_US;
    static long bufferFor(int multiplier){return multiplier>2?120_000:PLAYOUT_US;}
    static long bufferFor(int multiplier,boolean four,int w,int h,int percent){
        // At 25 fps the midpoint belongs 20 ms before the newer source.
        // At full tablet resolution allow one extra midpoint of compute time.
        long analysisPixels=(long)(w*percent/100)*(h*percent/100);
        if(four && multiplier==2 && (analysisPixels>=1_500_000 || (long)w*h>=5_000_000))
            return 100_000;
        return bufferFor(multiplier);
    }
    // A second queued job plus a pending probe can become permanently late
    // during menu animation, player speed changes or long multi-output batches.
    boolean limitQueue(int multiplier){
        return buffered && (period<33_000 || multiplier>2);
    }
    private final long[] source=new long[COUNT];
    // Twenty source intervals span exactly 48 or 96 refreshes at 25 fps.
    // Use a rolling observation rather than snapping between 24 and 25
    // whenever four quantised timestamps fall on the long side of a cycle.
    private final long[] filmWindow=new long[20];
    private int cursor,observed,confidence;
    // Average signed 20-frame errors so late/early deliveries cancel.
    // A true 24 fps source retains its +33 ms error across the window.
    private final long[] residuals=new long[5];
    private int residualCount,residualIndex;
    private long residualSum;
    private void resetLock(){
        cursor=observed=confidence=residualCount=residualIndex=0;
        residualSum=0;
    }
    boolean film25(){return buffered && confidence>=4 && period>=37_000 && period<=43_000;}
    private void observe(long now,long dt){
        if(dt==0 || dt>=(steady()?90_000:75_000))resetLock();
        if(observed==filmWindow.length){
            long residual=now-filmWindow[cursor]-800_000;
            if(steady()){
                if(residualCount==residuals.length)residualSum-=residuals[residualIndex];
                else residualCount++;
                residuals[residualIndex]=residual;
                residualIndex=(residualIndex+1)%residuals.length;
                residualSum+=residual;
                residual=residualSum/residualCount;
            }
            confidence=Math.max(0,Math.min(10,confidence+(Math.abs(residual)<=14_000?1:-1)));
        }else observed++;
        filmWindow[cursor]=now;
        cursor=(cursor+1)%filmWindow.length;
    }
    private long lockedPeriod(){
        if(film25() || coasting())return 40_000;
        // Stabilise the sample phase of a 25 fps stream quantised to 60 Hz.
        if(period>=38_250 && period<=40_850)return 40_000;
        if(period>40_850 && period<=43_000)return 41_667;
        if(period>=32_000 && period<=34_800)return 33_333;
        return period;
    }
    void clear(){coast=0;resumePts=-1;recovery=0;head=-1;count=0;resetLock();period=40_000;lastTarget=0;}
    int next(){return (head+1)%COUNT;}
    int reserveInput(){
        // A deferred thumbnail may remain pending across multiple display ticks.
        // Once overwritten, the old tail must never be sampled, even on a repeat.
        if(count==COUNT)count--;
        return next();
    }
    boolean staleProbe(long now,long start,boolean newer){
        // With continuous overload, avoid spending another full worker slot
        // on a sample already one source interval behind. Never drop a lone image.
        return buffered && newer && now-start>=Math.max(40000,period);
    }
    boolean push(long now,int kind){
        if(kind==NONE || (count!=0 && now<=lastCapture))return false;
        long dt=count==0?0:now-lastCapture;
        lastCapture=now;
        boolean wasLocked=film25();
        if(dt==0 || dt>=90000)coast=steady() && wasLocked && dt>110000 && dt<=250000?20:0;
        else if(coast>0)coast--;
        if(buffered)observe(now,dt);
        // A discontinuity still resets motion history. Advance only the first
        // recovered frame, then return to the normal delay over several frames.
        // COPY on the first new image still resets LSFG. The following
        // pair may use it as an anchor only if the next image is MOTION.
        boolean resume=steady() && dt>110_000 && dt<=250_000
            && period>=37_000 && period<=43_000;
        if(dt>110_000 || kind==COPY)recovery=resume?5:0;
        if(dt>110_000){count=0;period=40_000;lastTarget=0;}
        else if(buffered && count>=4 && dt<75_000){
            long average=(now-source[(head+COUNT-3)%COUNT])/4;
            if(average>=12_000 && average<=52_000)period=(period*7+average)/8;
        }else if(!buffered && dt>=12_000 && dt<65_000)period=(period*11+dt)/12;
        if(coast>0 && (period<37000 || period>43000))coast=0;
        // Smooth display quantization without letting a synthetic clock drift away.
        long pts=resume?now-30_000:now;
        if(resume)resumePts=pts;
        else if(dt>110_000 || kind==COPY)resumePts=-1;
        if(buffered && count>0 && period>=30_000 && period<=46_000){
            // A 66/16 ms capture burst should not produce a 33/8 ms output
            // burst. Correct slowly around the film clock, re-anchor on holds.
            long step=lockedPeriod(), expected=time[head]+step;
            long error=now-expected;
            // One delayed callback followed by a fast one is common at 120 Hz.
            // Bound phase correction so the following pair still has a display slot.
            // Keep isolated, late 25 fps captures from snapping the clock
            // forward by an entire source interval. Bound the advance to 15 ms
            // so the remaining GPU budget includes typical 32 ms jobs.
            if(steady() && (film25() || coasting()) && recovery==0 && kind==MOTION && dt<90000
                && error>=-45000 && error<=30000){
                // Smooth the early half of a burst without pulling late frames
                // forward beyond the compute budget. Never bridge a scene cut.
                pts=expected+error/32;
            }else if(steady() && kind==MOTION && recovery==0 && period>=37000 && period<=43000
                && dt>=75000 && dt<=90000 && error>42000 && error<=55000){
                pts=now-15000;
            }else if(steady() && kind==MOTION && period>=37_000 && period<=43_000
                && dt<90_000 && Math.abs(error)<=42_000 && (recovery>0 || dt>=75_000 || Math.abs(error)>30_000)){
                long correction=recovery>0?error/recovery:error/8;
                int limit=recovery>0?6000:4000;
                pts=expected+Math.max(-limit,Math.min(limit,correction));
            }else if(Math.abs(error)<=30_000 && dt<75_000){
                long correction=film25()?error/32:error/8;
                pts=expected+Math.max(-2000,Math.min(2000,correction));
            }
        }else if(count>0 && kind==MOTION && period>=26_000 && dt>=24_000 && dt<60_000){
            long error=now-(time[head]+lockedPeriod());
            if(Math.abs(error)<14_000)pts=now-error*7/8;
        }
        if(!resume && recovery>0)recovery--;
        if(count>0)pts=Math.max(time[head]+1,pts);
        head=next();time[head]=pts;source[head]=now;jump[head]=kind==COPY;count=Math.min(COUNT,count+1);
        return true;
    }
    boolean sample(long now){return sample(now,0,60);}
    boolean sample(long now,int multiplier,double budget){
        earlyOriginal=earlyPair=false;
        if(count==0)return false;
        // A 24 Hz film on a 60 Hz capture surface can alternate 33 and 50 ms.
        long delay=buffered?delayUs:Math.min(65_000,lockedPeriod()*3/2);
        long target=Math.max(lastTarget,now-delay);
        lastTarget=target;
        a=b=head;mix=0;
        for(int i=1;i<count && target<time[a];i++){
            b=a;a=(a+COUNT-1)%COUNT;
        }
        // For a brief hold that cannot safely use optical flow, divide
        // the excess dwell between the two originals. Never advance a cut.
        if(steady() && multiplier==2 && a!=b && !jump[b] && period>=37000 && period<=43000
            && pairCaptureUs()>90000 && pairCaptureUs()<=110000 && pairDisplayUs()>60000
            && target>=time[b]-Math.min(35000,(pairDisplayUs()-40000)/2)){
            a=b;earlyOriginal=true;return true;
        }
        if(a==b || target<=time[a] || jump[b] || !safePair(a,b) || period*budget<1_080_000){
            b=a;return true;
        }
        mix=(float)(target-time[a])/(time[b]-time[a]);
        // Fixed mode uses exactly M-1 permitted phases, regardless of display Hz.
        // A slower display or explicit cap simply skips unavailable time slots.
        if(multiplier>1)mix=Math.round(mix*multiplier)/(float)multiplier;
        if(mix<0.025f){b=a;mix=0;}
        else if(mix>0.975f){a=b;mix=0;}
        return true;
    }
    static final class Probe {
        final byte[] past;
        // The renderer passes a 64x36 luma grid. Store differences once so
        // neighbours can be checked without re-reading the GL buffer.
        private final byte[] delta;
        boolean ready;
        int bright;
        Probe(int pixels){past=new byte[pixels];delta=new byte[pixels];}
        int compare(ByteBuffer rgba){
            long sum=0;int changed=0,large=0,edges=0;boolean strongPair=false;
            bright=0;
            for(int i=0;i<past.length;i++){
                int y=rgba.get(i*4)&255;
                int diff=Math.abs(y-(past[i]&255));
                sum+=diff;if(diff>38)large++;if(y>14)bright++;
                delta[i]=(byte)diff;
                if(diff<=2)continue;
                changed++;
                if(past.length==64*36){
                    int left=(i%64==0)?0:delta[i-1]&255;
                    int above=i<64?0:delta[i-64]&255;
                    if(left>2)edges++;
                    if(above>2)edges++;
                    if(diff>12 && Math.max(left,above)>12)strongPair=true;
                }
            }
            // A moving mouth may affect only two adjacent high-contrast
            // samples or a few weak edges. An isolated spike or +/-1 level
            // of quantization noise across a held drawing must not create a
            // new frame. Compare against the last accepted image so that
            // gradual changes below the noise floor can accumulate.
            if(ready && !strongPair && edges<3 && changed<Math.max(4,past.length*.012))return NONE;
            boolean cut=!ready || sum>past.length*34L || large>past.length*0.34;
            for(int i=0;i<past.length;i++)past[i]=rgba.get(i*4);
            ready=true;return cut?COPY:MOTION;
        }
    }
}
