package cn.filmflow.lab;

import android.graphics.SurfaceTexture;
import java.io.*;
import java.nio.*;
import java.util.concurrent.atomic.AtomicBoolean;
import static android.opengl.GLES30.*;
import static android.opengl.GLES11Ext.GL_TEXTURE_EXTERNAL_OES;

final class FilmRenderer {
    static final int W=64,H=36;
    final ProjectionService host;
    final Cadence clock=new Cadence();
    final GpuTimer gpu=new GpuTimer();
    long totalUs,maxUs,swapUs,acquireUs,lastSwapAt,maxSwapGap;
    long maxCaptureGap,maxChangeGap,lastChange;
    private int movieLocked,movieInputs,longShortPairs,coastInputs,copyRestarts;
    private long priorInterval;
    int repeats,cuts;
    int submitted;
    final java.util.concurrent.atomic.AtomicInteger callbacks=new java.util.concurrent.atomic.AtomicInteger();
    final Cadence.Probe detector=new Cadence.Probe(W*H);
    final ByteBuffer pixels=ByteBuffer.allocateDirect(W*H*4);
    final AtomicBoolean pending=new AtomicBoolean();
    final float[] matrix=new float[16];
    final int[] images=new int[Cadence.COUNT];
    int source,capture,probe,seed,flow,consensus,present,fbo,small,field,wide,raw;
    int seedW,seedH,region,badgeChecks,holds,flowPercent;
    int w,h,outW,outH,gridW,gridH;
    final FrameGuard guard=new FrameGuard();
    final Cadence.Probe output=new Cadence.Probe(W*H);
    long fieldTime,lastStats,lastInput,lastReport,firstStamp,stampBase,prevPts,previousOutput,lastPresent;
    int changes,warps,draws,unique,received,darkOutput,keepAlive;
    final int[] pack=new int[3];
    final long[] fence=new long[3];
    int readIndex,queued,missedProbes;
    boolean asynchronous=true;
    String waiting;
    SurfaceTexture input;
    FilmRenderer(ProjectionService s){host=s;}
    private LsfgWorker lsfg;
    private boolean engine4;
    private String engineTag(){return engine4?"LSFG40":"LSFG31";}
    private long lastLate;
    private int survey,comparePrevious,engineScale,engineMultiplier;
    private final int[] inputPack=new int[1];
    private long inputFence,probePts,probeAt,probeTime,maxProbeTime,submitCaptureMax;
    private int probeCount,staleProbes;
    private Runnable onInput;
    private long lastDrawTick,largestTickGap;
    private int tickCount,advancedTailTicks,skippedJobs,balancedHolds;
    private int tailRecovered,tailTicks,sourceGaps,earlyUsed,earlyPolls,restoredPairs;
    private long pendingAt,callbackAt,stampAt,maxCallbackGap,maxStampGap,maxPendingAge;
    private boolean queueBlocked;
    boolean needsProbePoll(){return probing() && !queueBlocked;}
    private boolean deferred;
    private boolean surveySample;
    private void clearProbe(){
        if(inputFence!=0)glDeleteSync(inputFence);
        inputFence=0;
    }
    boolean probing(){return inputFence!=0;}
    private int session,detailProbe,rescued,reviewed;
    private final ByteBuffer diffs=ByteBuffer.allocateDirect(W*H*4);
    private WarmKey preload;
    boolean prewarm(WarmKey key){
        if(lsfg!=null && engine4==key.four && engineScale==key.flow && engineMultiplier==key.mult &&
            (preload!=null?preload.matchesEngine(key):w==key.x&&h==key.y))return lsfg.split();
        releaseEngine();
        try{
            engine4=key.four;engineScale=key.flow;engineMultiplier=key.mult;
            lsfg=new LsfgWorker(host,key.x,key.y,fbo,key.flow/100f,true,key.mult,key.four,onInput);
            if(!lsfg.split()){releaseEngine();return false;}
            preload=key;
            return true;
        }catch(RuntimeException|LinkageError|OutOfMemoryError e){
            SessionLog.event("PREWARM failed="+e.getClass().getSimpleName());
            releaseEngine();return false;
        }
    }
    void releaseEngine(){
        preload=null;
        if(lsfg!=null){lsfg.close();lsfg=null;}
        clearProbe();
        clock.buffered=false;
    }
    private void useIndependent(Throwable reason){
        SessionLog.event(engineTag()+" FALLBACK "+reason);
        discardSamples();
        releaseEngine();
        // The independent estimator samples a mip pyramid. Rebuild it only on fallback.
        for(int t:images){
            bind(0,t);glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_LINEAR_MIPMAP_NEAREST);
            glGenerateMipmap(GL_TEXTURE_2D);
        }
        int token=session;
        host.main.post(()->host.engineResult(token,false,false,false));
    }
    private final DiagWindow swaps=new DiagWindow(),swapCost=new DiagWindow();
    private int window;
    private boolean firstInput,firstMid;
    void reset(int x,int y,int token){
        swaps.reset();swapCost.reset();window=0;firstInput=firstMid=true;
        clearProbe();
        boolean warm=host.useLsfg && host.asyncLsfg && lsfg!=null &&
            (preload==null?x==w && y==h:preload.matches(x,y,host.lsfgPercent,host.lsfgMultiplier)) && engine4==host.lsfg4 && engineScale==host.lsfgPercent && engineMultiplier==host.lsfgMultiplier && lsfg.restart();
        if(preload!=null)SessionLog.event("PREWARM consumed="+warm+" key="+preload);
        preload=null;
        if(!warm)releaseEngine();
        probeCount=staleProbes=0;probeTime=maxProbeTime=submitCaptureMax=0;queueBlocked=false;
        lastSwapAt=maxSwapGap=0;
        lastDrawTick=largestTickGap=0;tickCount=advancedTailTicks=0;
        movieLocked=movieInputs=longShortPairs=coastInputs=copyRestarts=0;
        skippedJobs=balancedHolds=advancedTailTicks=tailRecovered=restoredPairs=earlyUsed=earlyPolls=tailTicks=sourceGaps=0;
        pendingAt=callbackAt=stampAt=maxCallbackGap=maxStampGap=maxPendingAge=0;
        session=token;rescued=reviewed=0;lastLate=-1;
        guard.clear();clock.clear();detector.ready=output.ready=false;
        firstStamp=prevPts=lastReport=0;lastStats=lastInput=System.nanoTime()/1000;
        fieldTime=previousOutput=-1;
        received=changes=warps=draws=keepAlive=unique=darkOutput=badgeChecks=holds=repeats=cuts=0;
        maxCaptureGap=maxChangeGap=lastChange=priorInterval=0;
        movieLocked=movieInputs=longShortPairs=coastInputs=copyRestarts=0;
        discardSamples();
        missedProbes=0;
        submitted=0;totalUs=maxUs=swapUs=acquireUs=0;gpu.takeUs();callbacks.set(0);
        waiting="no_input_callback";
        allocate(x,y);
        for(int t:images){
            bind(0,t);
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,host.useLsfg?GL_LINEAR:GL_LINEAR_MIPMAP_NEAREST);
        }
        if(host.useLsfg)try{
            long start=System.nanoTime();
            engine4=host.lsfg4;
            engineScale=host.lsfgPercent;engineMultiplier=host.lsfgMultiplier;
            SessionLog.event("resolution capture="+w+"x"+h+" motion="+(w*engineScale/100)+"x"+(h*engineScale/100)+
                " display="+outW+"x"+outH+" pixelMatch="+(w==outW && h==outH));
            SessionLog.event(engineTag()+" init "+w+"x"+h+" flow="+engineScale+" multiplier="+engineMultiplier+" warm="+warm);
            if(!warm){
                try{
                    lsfg=new LsfgWorker(host,w,h,fbo,engineScale/100f,host.asyncLsfg,engineMultiplier,engine4,onInput);
                }catch(RuntimeException|LinkageError e){
                    if(!engine4)throw e;
                    SessionLog.event("LSFG40 FALLBACK to=LSFG31 "+e);
                    engine4=false;
                    lsfg=new LsfgWorker(host,w,h,fbo,engineScale/100f,host.asyncLsfg,2,false,onInput);
                }
            }
            clock.steadyDouble=engine4 && engineMultiplier==2;
            clock.delayUs=DoubleGuard.buffer(engineMultiplier,engine4,w,h,engineScale,lsfg.split());
            boolean split=clock.buffered=lsfg.split();
            SessionLog.event(engineTag()+" READY initMs="+(System.nanoTime()-start)/1000000+" split="+clock.buffered+
                " bufferUs="+(clock.buffered?clock.delayUs:60000));
            boolean active4=engine4;
            host.main.post(()->host.engineResult(token,true,split,active4));
        }catch(RuntimeException|LinkageError|OutOfMemoryError e){useIndependent(e);}
        lastStats=lastInput=System.nanoTime()/1000;callbacks.set(0);
    }
    String read(String name){
        try(BufferedReader r=new BufferedReader(new InputStreamReader(host.getAssets().open(name),"UTF-8"))){
            StringBuilder s=new StringBuilder();String line;
            while((line=r.readLine())!=null)s.append(line).append('\n');
            return s.toString();
        }catch(IOException e){throw new IllegalStateException(name,e);}
    }
    int compile(int type,String file){
        int id=glCreateShader(type);glShaderSource(id,read(file));glCompileShader(id);
        int[] ok={0};glGetShaderiv(id,GL_COMPILE_STATUS,ok,0);
        if(ok[0]==0){SessionLog.event("shader compile failed file="+file);throw new IllegalStateException(file);}
        return id;
    }
    int program(String name){
        int vs=compile(GL_VERTEX_SHADER,"quad.vert"),fs=compile(GL_FRAGMENT_SHADER,name+".frag");
        int p=glCreateProgram();glAttachShader(p,vs);glAttachShader(p,fs);glLinkProgram(p);
        glDeleteShader(vs);glDeleteShader(fs);
        int[] ok={0};glGetProgramiv(p,GL_LINK_STATUS,ok,0);
        if(ok[0]==0){SessionLog.event("program link failed name="+name);throw new IllegalStateException(name);}
        glUseProgram(p);
        glUniform1i(glGetUniformLocation(p,"first"),0);
        glUniform1i(glGetUniformLocation(p,"second"),1);
        glUniform1i(glGetUniformLocation(p,"motion"),2);
        glUniform1i(glGetUniformLocation(p,"seed"),3);
        glUniform1i(glGetUniformLocation(p,"estimates"),4);
        return p;
    }
    int texture(int x,int y,boolean mip){
        int[] id={0};glGenTextures(1,id,0);
        int target=x==0?GL_TEXTURE_EXTERNAL_OES:GL_TEXTURE_2D;
        glBindTexture(target,id[0]);
        glTexParameteri(target,GL_TEXTURE_MIN_FILTER,mip?GL_LINEAR_MIPMAP_NEAREST:GL_LINEAR);
        glTexParameteri(target,GL_TEXTURE_MAG_FILTER,GL_LINEAR);
        glTexParameteri(target,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);
        glTexParameteri(target,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE);
        if(x>0){
            glTexStorage2D(target,mip?Math.min(6,32-Integer.numberOfLeadingZeros(Math.max(x,y))):1,GL_RGBA8,x,y);
        }
        return id[0];
    }
    void create(int x,int y,Runnable wake){
        onInput=wake;
        resize(x,y);
        SessionLog.event("GL renderer="+glGetString(GL_RENDERER)+" version="+glGetString(GL_VERSION));
        capture=program("input");probe=program("probe");flow=program("flow");present=program("present");
        detailProbe=program("detail");
        survey=program("survey");comparePrevious=glGetUniformLocation(survey,"comparePrevious");
        seed=program("seed");consensus=program("consensus");
        region=glGetUniformLocation(probe,"region");
        int[] fb={0};glGenFramebuffers(1,fb,0);fbo=fb[0];
        small=texture(W,H,false);source=texture(0,0,false);
        input=new SurfaceTexture(source);
        // Handle capture notifications on the owning EGL looper, independent
        // of Activity/HUD traversal. wake only posts work and never reenters GL.
        input.setOnFrameAvailableListener(t->{
            long now=System.nanoTime()/1000;
            if(callbackAt!=0)maxCallbackGap=Math.max(maxCallbackGap,now-callbackAt);
            callbackAt=now;
            if(!pending.get())pendingAt=now;
            callbacks.incrementAndGet();pending.set(true);wake.run();
        },new android.os.Handler(android.os.Looper.myLooper()));
        check("create");
        gpu.create();
        glGenBuffers(pack.length,pack,0);
        for(int p:pack){
            glBindBuffer(GL_PIXEL_PACK_BUFFER,p);
            glBufferData(GL_PIXEL_PACK_BUFFER,W*H*4,null,GL_STREAM_READ);
        }
        glBindBuffer(GL_PIXEL_PACK_BUFFER,0);
        if(glGetError()!=GL_NO_ERROR)fallback();
        glGenBuffers(1,inputPack,0);
        glBindBuffer(GL_PIXEL_PACK_BUFFER,inputPack[0]);
        glBufferData(GL_PIXEL_PACK_BUFFER,W*H*4,null,GL_STREAM_READ);
        glBindBuffer(GL_PIXEL_PACK_BUFFER,0);
        deferred=glGetError()==GL_NO_ERROR && inputPack[0]!=0;
    }
    void resize(int x,int y){outW=x;outH=y;}
    void allocate(int x,int y){
        if(x==w&&y==h)return;
        glDeleteTextures(images.length,images,0);
        w=x;h=y;
        for(int i=0;i<images.length;i++)images[i]=texture(w,h,true);
        flowPercent=0;
    }
    // Rescale only motion analysis. The source ring and final rendering keep
    // their full resolution, including when the setting changes mid-scene.
    void scaleMotion(int percent){
        if(flowPercent==percent)return;
        flowPercent=percent;
        if(field!=0)glDeleteTextures(3,new int[]{field,wide,raw},0);
        glActiveTexture(GL_TEXTURE2);
        int mw=Math.max(1,w*percent/100),mh=Math.max(1,h*percent/100);
        gridW=Math.max(1,mw/12);gridH=Math.max(1,mh/12);
        field=texture(gridW,gridH,false);
        seedW=Math.max(1,mw/32);seedH=Math.max(1,mh/32);
        wide=texture(seedW,seedH,false);raw=texture(gridW,gridH,false);
        for(int program:new int[]{seed,flow,present}){
            glUseProgram(program);
            glUniform1f(glGetUniformLocation(program,"motionScale"),percent*.01f);
        }
        fieldTime=-1;
        check("motion_scale");
        if(lsfg==null)SessionLog.event("motionScale="+percent+" analysis="+mw+"x"+mh+" source="+w+"x"+h);
    }
    void target(int tex,int x,int y,int prog){
        glUseProgram(prog);
        glBindFramebuffer(GL_FRAMEBUFFER,tex==0?0:fbo);
        if(tex!=0){
            glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,tex,0);
            if(glCheckFramebufferStatus(GL_FRAMEBUFFER)!=GL_FRAMEBUFFER_COMPLETE)throw new IllegalStateException("FBO");
        }
        glViewport(0,0,x,y);
    }
    void bind(int unit,int tex){glActiveTexture(GL_TEXTURE0+unit);glBindTexture(GL_TEXTURE_2D,tex);}
    void triangle(){glDrawArrays(GL_TRIANGLES,0,3);}
    void check(String stage){
        int code=glGetError();
        if(code==GL_NO_ERROR)return;
        SessionLog.event("GL "+stage+" error=0x"+Integer.toHexString(code));
        throw new IllegalStateException(stage);
    }
    private long sourceTime(long now){
        // MediaProjection timestamps may have an unrelated epoch. Translate only
        // deltas, rejecting stale frames and large discontinuities after a seek.
        long stamp=input.getTimestamp()/1000;
        if(stamp<=0)return now;
        if(stampAt>0){
            long gap=stamp-stampAt;
            maxStampGap=Math.max(maxStampGap,gap);
            if(gap>=110000){
                sourceGaps++;
                SessionLog.event("SOURCE_GAP stampUs="+gap+" acquireGapUs="+(now-lastInput)
                    +" eglTicks="+tickCount+" maxTickGapUs="+Math.max(largestTickGap,lastDrawTick==0?0:now-lastDrawTick)
                    +" callbackAgeUs="+(now-callbackAt)+" previousAgeUs="+(previousOutput<0?-1:now-lastPresent));
            }
        }
        largestTickGap=0;tickCount=0;stampAt=stamp;
        if(firstStamp==0){firstStamp=stamp;stampBase=now;}
        long mapped=stampBase+stamp-firstStamp;
        if(Math.abs(mapped-now)>55_000 || mapped<=prevPts){
            firstStamp=stamp;stampBase=now;mapped=now;
        }
        prevPts=mapped;
        return Math.min(mapped,now+4_000);
    }
    private boolean subtleChange(int next){
        // Inspect a denser grid only when the mip-filtered thumbnail looks still.
        // This catches moving line art which averages out in a 64 x 36 texel.
        reviewed++;
        bind(0,images[clock.head]);bind(1,next);
        target(small,W,H,detailProbe);triangle();
        diffs.clear();glReadPixels(0,0,W,H,GL_RGBA,GL_UNSIGNED_BYTE,diffs);
        check("detail_probe");
        int changed=0,large=0;
        for(int i=0;i<diffs.capacity();i++){
            int d=diffs.get(i)&255;
            if(d>=6)changed++;
            if(d>=22)large++;
        }
        return changed>=20 || large>=5;
    }
    private void survey(int next){
        bind(0,next);bind(1,clock.count==0?next:images[clock.head]);
        target(small,W,H,survey);
        glUniform1i(comparePrevious,clock.count==0?0:1);
        triangle();
    }
    private boolean fineMotion(){
        reviewed++;
        int changed=0,large=0;
        for(int i=0;i<W*H*4;i+=4){
            changed+=pixels.get(i+1)&255;
            large+=pixels.get(i+2)&255;
        }
        // Sixteen samples per cell instead of four. Require a small cluster
        // of strong changes or wider weak motion, never isolated hot pixels.
        return changed>=40 || large>=10;
    }
    // One outstanding thumbnail owns clock.next(). No new input can overwrite
    // that slot until the fence is signalled and the frame has been classified.
    private boolean collectProbe(){
        int state=glClientWaitSync(inputFence,0,0);
        if(state==GL_TIMEOUT_EXPIRED)return false;
        clearProbe();
        if(clock.staleProbe(System.nanoTime()/1000,probeAt,pending.get())){
            staleProbes++;
            return true;
        }
        boolean ok=false;
        if(state!=GL_WAIT_FAILED){
            glBindBuffer(GL_PIXEL_PACK_BUFFER,inputPack[0]);
            Buffer map=glMapBufferRange(GL_PIXEL_PACK_BUFFER,0,W*H*4,GL_MAP_READ_BIT);
            if(map instanceof ByteBuffer){
                pixels.clear();pixels.put((ByteBuffer)map);pixels.rewind();
                ok=glUnmapBuffer(GL_PIXEL_PACK_BUFFER);
            }
            glBindBuffer(GL_PIXEL_PACK_BUFFER,0);
        }
        int next=images[clock.next()];
        if(!ok){
            disableDeferred();
            survey(next);
            readProbe();
        }
        long elapsed=System.nanoTime()/1000-probeAt;
        probeCount++;probeTime+=elapsed;maxProbeTime=Math.max(maxProbeTime,elapsed);
        accept(probeAt,probePts,next);
        return true;
    }
    private void disableDeferred(){
        deferred=false;
        SessionLog.event("capture PBO unavailable gl="+glGetError());
    }
    private void readProbe(){
        pixels.clear();glReadPixels(0,0,W,H,GL_RGBA,GL_UNSIGNED_BYTE,pixels);
        check("input_probe");
    }
    private int acquire(long now){
        glActiveTexture(GL_TEXTURE0);glBindTexture(GL_TEXTURE_EXTERNAL_OES,source);
        input.updateTexImage();input.getTransformMatrix(matrix);
        if(pendingAt>0)maxPendingAge=Math.max(maxPendingAge,now-pendingAt);
        long pts=sourceTime(now);
        maxCaptureGap=Math.max(maxCaptureGap,now-lastInput);
        lastInput=now;received++;
        if(firstInput){firstInput=false;SessionLog.event("FIRST_INPUT attempt="+session);}
        int next=images[clock.reserveInput()];
        target(next,w,h,capture);
        glUniformMatrix4fv(glGetUniformLocation(capture,"transform"),1,false,matrix,0);
        triangle();
        bind(0,next);
        if(lsfg==null)glGenerateMipmap(GL_TEXTURE_2D);
        target(small,W,H,probe);
        FrameGuard.Badge badge=host.badgeProbe;
        if(!guard.opened && badge!=null && badgeChecks++<3){
            glUniform4f(region,badge.x,badge.y,badge.w,badge.h);triangle();
            pixels.clear();glReadPixels(0,0,W,H,GL_RGBA,GL_UNSIGNED_BYTE,pixels);
            glUniform4f(region,0,0,0,0);
            if(badge.matches(pixels)){
                SessionLog.event("FEEDBACK waiting badge captured");
                return FrameGuard.FEEDBACK;
            }
        }
        if(lsfg!=null)survey(next);else triangle();
        if(split() && deferred && guard.opened){
            glBindBuffer(GL_PIXEL_PACK_BUFFER,inputPack[0]);
            glReadPixels(0,0,W,H,GL_RGBA,GL_UNSIGNED_BYTE,0);
            glBindBuffer(GL_PIXEL_PACK_BUFFER,0);
            inputFence=glFenceSync(GL_SYNC_GPU_COMMANDS_COMPLETE,0);
            if(inputFence!=0 && glGetError()==GL_NO_ERROR){
                glFlush();
                probePts=pts;probeAt=now;
                return FrameGuard.WAIT;
            }
            clearProbe();disableDeferred();
            if(!lsfg.canCapture())return FrameGuard.WAIT;
        }
        readProbe();
        return accept(now,pts,next);
    }
    private int accept(long now,long pts,int next){
        int kind=detector.compare(pixels);
        if(kind==Cadence.NONE && clock.count>0 && (lsfg!=null?fineMotion():subtleChange(next))){
            kind=Cadence.MOTION;rescued++;
            for(int i=0;i<W*H;i++)detector.past[i]=pixels.get(i*4);
        }
        boolean wasDark=guard.bad!=0;
        int state=guard.inspect(pixels,now,kind!=Cadence.NONE);
        if(lastReport==0 || guard.bad==1 || (state==FrameGuard.WAIT && now-lastReport>600_000)){
            SessionLog.event("input centerMean="+guard.centerMean+" peak="+guard.peak+" lit="+guard.lit+
                " good="+guard.good+" changed="+guard.changes+" captureOffsetUs="+(pts-now));
            lastReport=now;
        }
        if(guard.bad>0 && !guard.opened){
            waiting="dark_center";
            clock.clear();detector.ready=false;
        }else{
            if(guard.opened && wasDark!=(guard.bad>0)){
                // Keep playing through dark transitions without estimating motion across them.
                kind=Cadence.COPY;
                SessionLog.event("fade dark="+(guard.bad>0)+" keep_playing");
            }
            waiting=guard.changes<2?"no_motion":"priming";
            long interval=clock.count==0?0:pts-clock.lastCapture;
            if(clock.push(pts,kind)){
                if(clock.steadyDouble && clock.buffered){
                    movieInputs++;
                    if(clock.film25())movieLocked++;
                    if(clock.coasting())coastInputs++;
                    if(kind==Cadence.COPY && interval>110000 && interval<=250000)copyRestarts++;
                    if(priorInterval>=65000 && priorInterval<90000 && interval>0 && interval<=25000
                        && kind==Cadence.MOTION)longShortPairs++;
                    priorInterval=kind==Cadence.MOTION?interval:0;
                }
                if(lsfg!=null)try{
                    boolean prime=clock.historyOnly();
                    if(prime && kind==Cadence.MOTION && clock.count>1)skippedJobs++;
                    lsfg.feed(next,clock.time[clock.head],prime);
                }catch(RuntimeException|LinkageError e){useIndependent(e);}
                changes++;
                if(kind==Cadence.COPY)cuts++;
                if(lastChange!=0)maxChangeGap=Math.max(maxChangeGap,now-lastChange);
                lastChange=now;
            }else if(kind==Cadence.NONE)repeats++;
        }
        return state;
    }
    void recordSwap(long duration,long eglUs){
        long now=System.nanoTime()/1000;
        if(lastSwapAt!=0){
            long gap=now-lastSwapAt;swaps.add(gap);
            maxSwapGap=Math.max(maxSwapGap,gap);
            if(gap>=60000 && clock.steadyDouble && clock.buffered)
                SessionLog.event("SWAP_GAP gapUs="+gap+" sourceAgeUs="+(now-lastInput)
                    +" rawPairUs="+clock.pairCaptureUs()+" displayPairUs="+clock.pairDisplayUs()
                    +" phase="+clock.mix+" early="+clock.earlyPair+" eglUs="+eglUs);
        }
        swapCost.add(eglUs);lastSwapAt=now;
        submitted++;totalUs+=duration;maxUs=Math.max(maxUs,duration);swapUs+=eglUs;
    }
    private void stats(long now,int token){
        long interval=now-lastStats;
        if(interval<1_000_000)return;
        double rate=1_000_000./interval;
        int in=(int)Math.round(changes*rate),out=(int)Math.round(unique*rate),mid=(int)Math.round(warps*rate);
        long cpu=submitted==0?-1:totalUs/submitted,gpuUs=gpu.takeUs();
        final int win=++window;
        String id=" attempt="+token+" win="+win;
        SessionLog.event("STATS"+id+" intervalUs="+interval+" callbacks="+callbacks.getAndSet(0)+" capture="+received+
            " inFPS="+in+" outFPS="+out+" interpolated="+mid+
            " draws="+draws+" keepAlive="+keepAlive+" periodUs="+clock.period+" centerMean="+guard.centerMean+
            " outputLit="+output.bright+" inputAgeMs="+(now-lastInput)/1000+
            " staleProbes="+staleProbes+" probeAsync="+(deferred&&split())+" probeUs="+(probeTime/Math.max(1,probeCount))+
            " probeMaxUs="+maxProbeTime+" acquireMaxUs="+submitCaptureMax+
            " avgAcquireUs="+(acquireUs/Math.max(1,received))+" avgSubmitUs="+cpu+" peakSubmitUs="+maxUs+
            " maxSwapGapMs="+maxSwapGap/1000+" film25="+clock.film25()+" avgSwapUs="+(swapUs/Math.max(1,submitted))+" gpuPassUs="+gpuUs+
            " heldSlots="+holds+" repeats="+repeats+" copyOnly="+cuts+" maxCaptureGapMs="+maxCaptureGap/1000+
            " coastInputs="+coastInputs+" copyRestarts="+copyRestarts+
            " movieLocked="+movieLocked+" movieInputs="+movieInputs+" longShortPairs="+longShortPairs+
            " skippedJobs="+skippedJobs+" balancedHolds="+balancedHolds+
            " advancedTailTicks="+advancedTailTicks+" tailRecovered="+tailRecovered+" restoredPairs="+restoredPairs+" earlyUsed="+earlyUsed+" earlyPolls="+earlyPolls+
            " tailWaitTicks="+tailTicks+" sourceGaps="+sourceGaps+
            " callbackGapMs="+maxCallbackGap/1000+" stampGapMs="+maxStampGap/1000+" pendingAgeMs="+maxPendingAge/1000+
            " maxChangeGapMs="+maxChangeGap/1000+" motionScale="+(lsfg==null?flowPercent:host.lsfgPercent)+
            " detailChecks="+reviewed+" rescued="+rescued+(lsfg==null?" engine=GLES":" engine="+engineTag())+
            " missedProbes="+missedProbes+" async="+asynchronous);
        if(lsfg!=null)SessionLog.event("LSFG"+id+" mult="+engineMultiplier+" engine="+engineTag()+lsfg.stats());
        int drawn=(int)Math.round((draws-keepAlive)*rate);
        final int swapRate=DiagWindow.rate(submitted,interval);
        final int pub=lsfg==null?-1:DiagWindow.rate(lsfg.published(),interval);
        final int hit=lsfg==null?-1:lsfg.hits(),miss=lsfg==null?-1:lsfg.misses();
        SessionLog.event("OUTPUT"+id+" intervalUs="+interval+" swaps="+submitted+" swapFPS="+swapRate+
            " drawnFPS="+drawn+" pubFPS="+pub+" motionFPS="+in+" captureFPS="+DiagWindow.rate(received,interval)+
            swaps.take("swapGap")+swapCost.take("swapCost"));
        boolean ls=lsfg!=null;
        long jobUs=ls?lsfg.lastJobUs():0;
        host.main.post(()->host.report(token,in,out,mid,interval,cpu,gpuUs,drawn,ls,jobUs,win,swapRate,pub,hit,miss));
        probeCount=staleProbes=0;probeTime=maxProbeTime=submitCaptureMax=0;
        movieLocked=movieInputs=longShortPairs=coastInputs=copyRestarts=0;
        skippedJobs=balancedHolds=advancedTailTicks=tailRecovered=restoredPairs=earlyUsed=earlyPolls=tailTicks=sourceGaps=0;
        maxCallbackGap=maxStampGap=maxPendingAge=0;
        changes=warps=draws=keepAlive=unique=received=reviewed=rescued=0;lastStats=now;
        submitted=missedProbes=holds=repeats=cuts=0;maxSwapGap=totalUs=maxUs=swapUs=acquireUs=maxCaptureGap=maxChangeGap=0;
    }
    private void discardSamples(){
        for(int i=0;i<fence.length;i++){
            if(fence[i]!=0)glDeleteSync(fence[i]);
            fence[i]=0;
        }
        readIndex=queued=0;
    }
    private void fallback(){
        glBindBuffer(GL_PIXEL_PACK_BUFFER,0);
        discardSamples();
        asynchronous=false;
        SessionLog.event("PBO unavailable; using direct output samples gl="+glGetError());
    }
    private void countSample(ByteBuffer data){
        for(int i=0;i<W*H*4;i+=4){
            int y=surveySample?(data.get(i)&255):(54*(data.get(i)&255)+183*(data.get(i+1)&255)+19*(data.get(i+2)&255))>>8;
            pixels.put(i,(byte)y);
        }
        boolean changed=output.compare(pixels)!=Cadence.NONE;
        if(output.bright==0 && guard.lit>30 && guard.good>5){darkOutput++;return;}
        darkOutput=0;
        if(changed)unique++;
    }
    private void pollSamples(){
        while(queued>0){
            int state=glClientWaitSync(fence[readIndex],0,0);
            if(state==GL_TIMEOUT_EXPIRED)return;
            if(state==GL_WAIT_FAILED){fallback();return;}
            glBindBuffer(GL_PIXEL_PACK_BUFFER,pack[readIndex]);
            Buffer mapped=glMapBufferRange(GL_PIXEL_PACK_BUFFER,0,W*H*4,GL_MAP_READ_BIT);
            if(!(mapped instanceof ByteBuffer)){fallback();return;}
            countSample((ByteBuffer)mapped);
            if(!glUnmapBuffer(GL_PIXEL_PACK_BUFFER)){fallback();return;}
            glBindBuffer(GL_PIXEL_PACK_BUFFER,0);
            glDeleteSync(fence[readIndex]);fence[readIndex]=0;
            readIndex=(readIndex+1)%pack.length;
            queued--;
        }
    }
    private void sampleOutput(){
        // Verify the first image synchronously before revealing the output window.
        // Later frames never wait for an unfinished statistics readback.
        if(!asynchronous || !output.ready || darkOutput!=0){
            pixels.clear();glReadPixels(0,0,W,H,GL_RGBA,GL_UNSIGNED_BYTE,pixels);
            check("output_probe");
            countSample(pixels);
        }else if(queued<pack.length){
            int i=(readIndex+queued)%pack.length;
            glBindBuffer(GL_PIXEL_PACK_BUFFER,pack[i]);
            glReadPixels(0,0,W,H,GL_RGBA,GL_UNSIGNED_BYTE,0);
            glBindBuffer(GL_PIXEL_PACK_BUFFER,0);
            fence[i]=glFenceSync(GL_SYNC_GPU_COMMANDS_COMPLETE,0);
            if(fence[i]==0 || glGetError()!=GL_NO_ERROR){fallback();return;}
            queued++;
        }else missedProbes++;
    }
    boolean split(){return lsfg!=null && lsfg.split();}
    boolean takeInput(long now){
        if(lsfg!=null)try{lsfg.check();}
        catch(RuntimeException e){useIndependent(e);}
        // A pending probe can overlap the two worker slots, but admission to
        // the LSFG queue is always limited to two, even on a burst of callbacks.
        queueBlocked=false;
        if(probing()){
            // Avoid generating a full extra frame of backlog. On overload a
            // completion callback wakes us, instead of polling a busy worker.
            boolean shallow=clock.limitQueue(engineMultiplier) || now-probeAt>16_000;
            if(!lsfg.canCapture(shallow)){queueBlocked=true;return false;}
            if(!collectProbe())return false;
        }
        if(!pending.get())return false;
        if(lsfg!=null && !(split() && deferred && guard.opened) && !lsfg.canCapture())return false;
        now=Math.max(now,System.nanoTime()/1000);
        if(!pending.getAndSet(false))return false;
        long start=System.nanoTime();
        int result=acquire(now);
        long cost=(System.nanoTime()-start)/1000;
        acquireUs+=cost;submitCaptureMax=Math.max(submitCaptureMax,cost);
        return result==FrameGuard.FEEDBACK;
    }
    // null requests a swap, empty means wait, any other code retracts the overlay.
    String draw(long now,int token,int multiplier,double budget){
        long actualTick=System.nanoTime()/1000;
        if(lastDrawTick!=0)largestTickGap=Math.max(largestTickGap,actualTick-lastDrawTick);
        lastDrawTick=actualTick;tickCount++;
        scaleMotion(host.flowPercent);
        pollSamples();
        if(!split() && takeInput(now))return "feedback";
        stats(now,token);
        if(lsfg!=null)multiplier=engineMultiplier;
        if(!guard.opened||!clock.sample(now,multiplier,budget))return "";
        if(guard.bad==0 && now-lastInput>8_000_000)return "input_stalled";
        if(lsfg!=null && multiplier==2 && clock.tryResumePair(previousOutput,now-lastPresent))earlyPolls++;
        long pts=clock.time[clock.a]+Math.round(clock.mix*(clock.time[clock.b]-clock.time[clock.a]));
        // Don't show an earlier original while the normal timeline catches up.
        if(clock.steadyDouble && clock.buffered && pts<previousOutput)return "";
        // A held drawing is common in animation. Refresh occasionally for the
        // surface watchdog without counting the held frame as extra motion.
        if(multiplier==2 && clock.spaceTail(now,lastInput,lastPresent,previousOutput,
                pending.get() || probing())){
            if(now-lastInput<85000)advancedTailTicks++;
            tailTicks++;return "";
        }
        if(previousOutput==pts && now-lastPresent<700_000){holds++;return "";}
        boolean held=previousOutput==pts;
        if(!held && clock.earlyOriginal)balancedHolds++;
        int generated=0;
        LsfgWorker producer=lsfg;
        if(producer!=null && multiplier==2 && budget<=61 && !held &&
                clock.canRetryTail(now,lastInput,previousOutput,pending.get() || probing()))try{
            generated=producer.midpoint(clock.time[clock.head],1);
            if(generated!=0){
                clock.selectTailMidpoint();
                pts=clock.time[clock.a]+Math.round(.5f*clock.pairDisplayUs());
                tailRecovered++;
            }
            // If the texture is unavailable present the original on this same tick.
        }catch(RuntimeException|LinkageError e){useIndependent(e);producer=null;}
        if(generated==0 && producer!=null && clock.mix>0)try{
            long end=clock.time[clock.b];
            int ordinal=Math.round(clock.mix*engineMultiplier);
            generated=producer.midpoint(end,ordinal);
            if(generated==0){
                if(clock.earlyPair)return "";
                if(lastLate!=pts){producer.late();lastLate=pts;}
                // Keep the last frame and retry only while this pair is due.
                // Never stall scanout or launch a competing fallback compute pass.
                return "";
            }
            if(clock.earlyPair)earlyUsed++;
            if(clock.steadyDouble && clock.pairDisplayUs()>90000)restoredPairs++;
        }catch(RuntimeException|LinkageError e){useIndependent(e);}
        if(firstMid && generated!=0){firstMid=false;SessionLog.event("FIRST_MID_HIT attempt="+session);}
        lastPresent=now;
        gpu.begin();
        try{
            String result=render(pts,generated);
            if(held && result==null)keepAlive++;
            return result;
        }
        finally{
            gpu.end();
            if(generated!=0 && lsfg==producer)producer.releaseMidpoint();
        }
    }
    private String render(long pts,int generated){
        float phase=generated==0?clock.mix:0;
        bind(0,generated==0?images[clock.a]:generated);bind(1,images[clock.b]);
        if(phase>0 && fieldTime!=clock.time[clock.b]){
            target(wide,seedW,seedH,seed);triangle();
            bind(3,wide);target(raw,gridW,gridH,flow);triangle();
            bind(4,raw);target(field,gridW,gridH,consensus);triangle();
            fieldTime=clock.time[clock.b];
        }
        bind(2,field);
        previousOutput=pts;
        // Estimate different images from a small run of the presentation shader.
        surveySample=lsfg!=null;
        if(surveySample){
            target(small,W,H,survey);
            glUniform1i(comparePrevious,0);triangle();
        }else{
            target(small,W,H,present);
            glUniform1f(glGetUniformLocation(present,"phase"),phase);triangle();
        }
        sampleOutput();
        if(darkOutput!=0){
            previousOutput=-1;
            if(darkOutput>=3){
                if(lsfg==null)return "black_output";
                useIndependent(new IllegalStateException("unexpected black output"));
                darkOutput=0;discardSamples();output.ready=false;
            }
            return "";
        }
        target(0,outW,outH,present);
        glClearColor(0,0,0,1);glClear(GL_COLOR_BUFFER_BIT);
        float scale=Math.min((float)outW/w,(float)outH/h);
        int x=Math.round(w*scale),y=Math.round(h*scale);
        glViewport((outW-x)/2,(outH-y)/2,x,y);
        glUniform1f(glGetUniformLocation(present,"phase"),phase);triangle();
        check("present");
        if(clock.mix>0)warps++;
        draws++;
        return null;
    }
}
