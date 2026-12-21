package cn.filmflow.lab;

import android.content.Context;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import static android.opengl.GLES30.*;

/** All native calls remain on one EGL owner. Only published textures cross contexts. */
final class LsfgBridge {
    private static native void translate(byte[][] inputs);
    private static native void openNative(int w,int h,float scale,int[] textures,boolean four);
    private static native void dispatch(boolean prime,int output);
    private static native void syncNative();
    private static native void closeNative();

    private final String tag;
    static String validate(String path){return validate(path,false);}
    static String validate(String path,boolean four){
        String tag=four?"LSFG40":"LSFG31";
        try{
            byte[][] shaders=LsfgResources.read(new File(path),four);
            System.loadLibrary("filmflow31");
            translate(shaders);
            SessionLog.event(tag+" translated="+shaders.length+" precision=FP32");
            return "";
        }catch(IOException e){
            SessionLog.event(tag+" incompatible_resources "+e.getMessage());
            return e.getMessage()==null?"请检查正版 Lossless.dll 文件。":e.getMessage();
        }catch(LinkageError | RuntimeException e){
            SessionLog.event(tag+" translate_error "+e);
            return "无法加载 ARM64 引擎或转换 LSFG 着色器，请导出日志。";
        }
    }

    private final int[] shared,indices;
    private final int w,h,fbo;
    private final int[] cached;
    private final FrameSlots slots;
    private int slot;
    private boolean open,pending;
    private long end=-1;
    private int jobs,used,missing,completed,over40;
    long lastJobUs;
    private long waitUs,peakWaitUs,computeUs,peakComputeUs,publishUs,peakPublishUs;
    private final boolean split,direct;
    LsfgBridge(Context app,int width,int height,int frameBuffer,float scale,boolean split,int multiplier,boolean four){
        tag=four?"LSFG40":"LSFG31";
        this.split=split;
        direct=four;
        int phases=multiplier-1;
        slots=new FrameSlots(phases);
        cached=new int[FrameSlots.SIZE*phases];
        shared=new int[2+(direct?FrameSlots.SIZE:phases)];
        indices=new int[phases];
        w=width;h=height;fbo=frameBuffer;
        String error=validate(LsfgSettings.dll(app).getAbsolutePath(),four);
        if(!error.isEmpty())throw new IllegalStateException(error);
        long at=System.nanoTime();
        openNative(w,h,scale,shared,four);
        SessionLog.event(tag+" pipelineMs="+(System.nanoTime()-at)/1000000);
        open=true;
        try{
            if(direct){
                System.arraycopy(shared,2,cached,0,cached.length);
                SessionLog.event(tag+" output=direct slots="+cached.length);
            }else glGenTextures(cached.length,cached,0);
            if(!direct)for(int t:cached){
                glBindTexture(GL_TEXTURE_2D,t);
                glTexStorage2D(GL_TEXTURE_2D,1,GL_RGBA8,w,h);
                glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_LINEAR);
                glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_LINEAR);
                glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);
                glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE);
            }
            if(four)testMotion();
            test();
        }catch(RuntimeException | Error e){close();throw e;}
    }
    private void source(int texture){
        glBindFramebuffer(GL_FRAMEBUFFER,fbo);
        glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,texture,0);
        if(glCheckFramebufferStatus(GL_FRAMEBUFFER)!=GL_FRAMEBUFFER_COMPLETE)
            throw new IllegalStateException(tag+" FBO incomplete");
    }
    private void copyTo(int dest){
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D,dest);
        glCopyTexSubImage2D(GL_TEXTURE_2D,0,0,0,0,0,w,h);
        check();
    }
    private void check(){
        int code=glGetError();
        if(code!=GL_NO_ERROR)throw new IllegalStateException(tag+" GL error "+code);
    }
    // Verify production and consumption of the same offscreen image through
    // EGL -> Vulkan -> EGL. No test frame is swapped to the display.
    // Exercise both history slots using an offscreen checker moving 24 px.
    // Sample the entire cross-section: an endpoint copy fails the centroid
    // check and a 50/50 dissolve fails the edge contrast check.
    private void checker(int texture,int x0){
        source(texture);
        glClearColor(32/255f,32/255f,32/255f,1);glClear(GL_COLOR_BUFFER_BIT);
        glEnable(GL_SCISSOR_TEST);
        try{
            for(int y=h/2-99;y<h/2+100;){
                int next=Math.min(h/2+100,(y/16+1)*16);
                for(int x=0;x<160;x+=16){
                    float gray=((x/16+y/16)%2==1?227:170)/255f;
                    glScissor(x0+x,y,16,next-y);
                    glClearColor(gray,gray,gray,1);glClear(GL_COLOR_BUFFER_BIT);
                }
                y=next;
            }
        }finally{glDisable(GL_SCISSOR_TEST);glClearColor(0,0,0,1);}
    }
    private void testMotion(){
        int x0=w/2-90;
        checker(shared[0],x0);
        glFinish();check();
        dispatch(false,-1);syncNative();
        checker(shared[1],x0+24);glFinish();check();
        long start=System.nanoTime();
        dispatch(false,0);syncNative();
        long us=(System.nanoTime()-start)/1000;
        source(shared[2]);
        ByteBuffer pixels=ByteBuffer.allocateDirect(224*32*4);
        glReadPixels(x0-20,h/2-16,224,32,GL_RGBA,GL_UNSIGNED_BYTE,pixels);check();
        long moment=0,mass=0,edge=0;
        for(int y=0;y<32;y++)for(int x=0;x<224;x++){
            int r=pixels.get((y*224+x)*4)&255;
            int value=Math.max(0,r-40);
            moment+=x*value;mass+=value;
            if(x>=36 && x<40)edge+=r;
            if(x>=24 && x<28)edge-=r;
        }
        double error=Math.abs(moment/(double)Math.max(1,mass)-111.5);
        SessionLog.event(tag+" motionTest offsetErrorPx="+error+" contrast="+edge/128+" dispatchUs="+us);
        if(error>4 || edge/128<55 || mass<450000)
            throw new IllegalStateException(tag+" midpoint check failed");
    }
    private void test(){
        try{
            glEnable(GL_SCISSOR_TEST);
            for(int i=0;i<2;i++){
                source(shared[i]);
                for(int q=0;q<4;q++){
                    glScissor((q&1)*w/2,(q>>1)*h/2,w/2,h/2);
                    glClearColor((q&1)==0?.20f:.80f,q<2?.25f:.75f,.45f,1);
                    glClear(GL_COLOR_BUFFER_BIT);
                }
            }
        }finally{glDisable(GL_SCISSOR_TEST);glClearColor(0,0,0,1);}
        glFinish();check();
        dispatch(true,0);syncNative();
        if(direct){
            dispatch(false,1);syncNative();
            dispatch(false,2);syncNative();
        }else{dispatch(true,0);syncNative();}
        for(int i=2;i<shared.length;i++){
            source(shared[i]);
            verifyPixels();
        }
        SessionLog.event(tag+" loopback=pass");
    }
    // A valid share group must also expose the output to the window context.
    void verifyShared(int windowFbo){
        glBindFramebuffer(GL_FRAMEBUFFER,windowFbo);
        try{
            for(int i=2;i<shared.length;i++){
                glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,shared[i],0);
                if(glCheckFramebufferStatus(GL_FRAMEBUFFER)!=GL_FRAMEBUFFER_COMPLETE)
                    throw new IllegalStateException("shared texture unavailable");
                verifyPixels();
            }
        }finally{
            glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,0,0);
            glBindFramebuffer(GL_FRAMEBUFFER,0);
            for(int i=0;i<8 && glGetError()!=GL_NO_ERROR;i++){}
        }
    }
    private void verifyPixels(){
        ByteBuffer p=ByteBuffer.allocateDirect(4);
        for(int q=0;q<4;q++){
            glReadPixels((1+2*(q&1))*w/4,(1+2*(q>>1))*h/4,1,1,GL_RGBA,GL_UNSIGNED_BYTE,p);
            check();
            int r=p.get(0)&255,g=p.get(1)&255,b=p.get(2)&255;
            if(Math.abs(r-((q&1)==0?51:204))>50 || Math.abs(g-(q<2?64:191))>50 || Math.abs(b-115)>50)
                throw new IllegalStateException(tag+" loopback failed q="+q+" rgb="+r+","+g+","+b);
        }
    }
    private int reserveOutput(){
        int index=slots.reserve();
        long fence=slots.takeFence(index);
        if(fence!=0){
            glWaitSync(fence,0,GL_TIMEOUT_IGNORED);
            glDeleteSync(fence);
        }
        return index;
    }
    // 4.0 writes a leased display slot directly. Its release fence must be
    // satisfied before Vulkan acquires it. Only publish after device completion.
    private int phase1Hits,phase2Hits,published,lookups,failedLookups;
    private long copyTotalUs;
    private final DiagWindow waitWindow=new DiagWindow();
    private final DiagWindow publishWindow=new DiagWindow();
    private long dispatchNs;
    int lastPublished,lastUsed,lastMissing;
    private void finish(){
        if(!pending)return;
        long start=System.nanoTime();
        syncNative();
        long elapsed=(System.nanoTime()-start)/1000;
        synchronized(this){waitUs+=elapsed;peakWaitUs=Math.max(peakWaitUs,elapsed);}
        pending=false;
        if(end>=0){
            long copyStart=System.nanoTime();
            if(!direct){
                for(int phase=0;phase<indices.length;phase++){
                    int index=indices[phase]=reserveOutput();
                    source(shared[2+phase]);copyTo(cached[index]);
                }
                if(split)glFinish();
            }
            slots.publishPair(indices,end);
            long done=System.nanoTime();
            synchronized(this){
                published+=indices.length;
                waitWindow.add(elapsed);
                copyTotalUs+=(done-copyStart)/1000;
                publishWindow.add((done-dispatchNs)/1000);
            }
        }
    }
    void feed(int image,long time,boolean prime){
        long start=System.nanoTime();
        finish();
        dispatchNs=System.nanoTime();
        source(image);
        if(direct){
            // The history-only prefix needs one new input and no output slot.
            if(!prime)indices[0]=reserveOutput();
            copyTo(shared[slot]);
            glFinish();check();
            dispatch(false,prime?-1:indices[0]);
            slot^=1;
        }else{
            if(prime){copyTo(shared[0]);copyTo(shared[1]);}
            else copyTo(shared[slot]);
            glFinish();check();
            dispatch(prime,0);
            if(!prime)slot^=1;
        }
        if(!prime)synchronized(this){jobs++;}
        pending=true;end=prime?-1:time;
        if(split){
            finish();
            if(prime)return;
            long elapsed=(System.nanoTime()-start)/1000;
            synchronized(this){
                long lag=System.nanoTime()/1000-time;
                publishUs+=lag;peakPublishUs=Math.max(peakPublishUs,lag);
                completed++;if(elapsed>40000)over40++;
                computeUs+=elapsed;peakComputeUs=Math.max(peakComputeUs,elapsed);
            }
        }
    }
    int midpoint(long target,int ordinal){
        if(!split && pending && end==target)finish();
        int i=slots.acquire(FrameSlots.key(target,ordinal));
        lookups++;if(i<0){failedLookups++;return 0;}
        if(ordinal==1)phase1Hits++;else if(ordinal==2)phase2Hits++;
        used++;return cached[i];
    }
    void releaseMidpoint(){
        long fence=0;
        if(split){
            fence=glFenceSync(GL_SYNC_GPU_COMMANDS_COMPLETE,0);
            if(fence==0)glFinish();else glFlush();
        }
        slots.release(fence);
    }
    void discardPublished(){
        slots.invalidate();
        stats();
    }
    void late(){missing++;}
    synchronized String stats(){
        lastJobUs=computeUs/Math.max(1,completed);
        String s=" lsfgJobs="+jobs+" phases="+indices.length+" phaseJobs="+(jobs*indices.length)+" lsfgUsed="+used+" lsfgMiss="+missing+
            " lsfgWaitUs="+waitUs+" lsfgPeakWaitUs="+peakWaitUs+
            " split="+split+" jobUs="+lastJobUs+" jobMaxUs="+peakComputeUs+" jobCount="+completed+" jobOver40ms="+over40+
            " publishUs="+(publishUs/Math.max(1,completed))+" publishMaxUs="+peakPublishUs+
            " expiredMid="+slots.takeExpired()+" passedMid="+slots.takeSuperseded();
        lastPublished=published;lastUsed=used;lastMissing=failedLookups;
        s+=" phase1Hits="+phase1Hits+" phase2Hits="+phase2Hits+" published="+published+" requests="+lookups+" lookupMiss="+failedLookups+
            " copyPublishTotalUs="+copyTotalUs+waitWindow.take("syncWait")+publishWindow.take("feedPublish");
        phase1Hits=phase2Hits=published=lookups=failedLookups=0;copyTotalUs=0;
        jobs=used=missing=completed=over40=0;waitUs=peakWaitUs=computeUs=peakComputeUs=publishUs=peakPublishUs=0;
        return s;
    }
    void close(){
        if(!open)return;
        open=false;
        glFinish();
        glBindFramebuffer(GL_FRAMEBUFFER,0);
        for(int i=0;i<cached.length;i++){
            long fence=slots.takeFence(i);
            if(fence!=0)glDeleteSync(fence);
        }
        if(!direct)glDeleteTextures(cached.length,cached,0);
        closeNative();
        for(int i=0;i<8 && glGetError()!=GL_NO_ERROR;i++){}
    }
}
