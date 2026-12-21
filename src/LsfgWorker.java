package cn.filmflow.lab;

import android.content.Context;
import android.opengl.*;
import android.os.Handler;
import android.os.HandlerThread;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import static android.opengl.EGL14.*;
import static android.opengl.GLES30.*;

/** GPU generation runs in a shared offscreen context. FilmEGL retains the window.
 * The six source textures cannot wrap while at most two jobs are outstanding.
 * Only initialization and shutdown join this thread. */
final class LsfgWorker {
    private final HandlerThread thread=new HandlerThread("FilmLSFG");
    private final EGLDisplay display=eglGetCurrentDisplay();
    private final EGLContext parent=eglGetCurrentContext();
    private EGLContext own=EGL_NO_CONTEXT;
    private EGLSurface offscreen=EGL_NO_SURFACE;
    private Handler worker;
    private final AtomicInteger queued=new AtomicInteger();
    private final Runnable wake;
    private final java.util.concurrent.atomic.AtomicBoolean waiting=new java.util.concurrent.atomic.AtomicBoolean();
    private final int passes;
    private volatile Throwable failure;
    private volatile boolean closing;
    private LsfgBridge engine;
    private int blocked,highWater;
    private final int[] fb=new int[1];

    LsfgWorker(Context app,int w,int h,int fbo,float scale,boolean asynchronous,int multiplier,boolean four,Runnable wake){
        String tag=four?"LSFG40":"LSFG31";
        this.wake=wake;
        passes=multiplier-1;
        if(!asynchronous){
            engine=new LsfgBridge(app,w,h,fbo,scale,false,multiplier,four);
            SessionLog.event(tag+" path=serial selected");
            return;
        }
        thread.start();worker=new Handler(thread.getLooper());
        joinCommand(()->{
            init();
            engine=new LsfgBridge(app,w,h,fb[0],scale,true,multiplier,four);
        });
        if(failure==null)try{engine.verifyShared(fbo);}
        catch(RuntimeException e){failure=e;}
        if(failure!=null){
            SessionLog.event(tag+" shared_setup_failed "+failure);
            boolean modelFailed=four && engine==null && fb[0]!=0;
            stopWorker();
            if(modelFailed)throw new IllegalStateException("LSFG40 initialization",failure);
            failure=null;
            engine=new LsfgBridge(app,w,h,fbo,scale,false,multiplier,four);
            SessionLog.event(tag+" path=serial");
        }else SessionLog.event(tag+" path=split slots="+(passes*FrameSlots.SIZE));
    }
    private void init(){
        int[] id=new int[1],count=new int[1];
        EGLConfig[] c=new EGLConfig[1];
        if(!eglQueryContext(display,parent,EGL_CONFIG_ID,id,0) ||
           !eglChooseConfig(display,new int[]{EGL_CONFIG_ID,id[0],EGL_NONE},0,c,0,1,count,0) || count[0]!=1)
            throw new IllegalStateException("no shared config");
        own=eglCreateContext(display,c[0],parent,new int[]{EGL_CONTEXT_CLIENT_VERSION,3,EGL_NONE},0);
        if(own==EGL_NO_CONTEXT)throw new IllegalStateException("create shared context "+eglGetError());
        offscreen=eglCreatePbufferSurface(display,c[0],new int[]{EGL_WIDTH,1,EGL_HEIGHT,1,EGL_NONE},0);
        if(offscreen==EGL_NO_SURFACE)eglGetError(); // Allow surfaceless drivers.
        if(!eglMakeCurrent(display,offscreen,offscreen,own))
            throw new IllegalStateException("offscreen current "+eglGetError());
        glGenFramebuffers(1,fb,0);
        if(fb[0]==0)throw new IllegalStateException("no offscreen FBO");
    }
    private void joinCommand(Runnable fn){
        CountDownLatch latch=new CountDownLatch(1);
        if(!worker.post(()->{
            try{fn.run();}
            catch(RuntimeException|LinkageError|OutOfMemoryError e){failure=e;}
            finally{latch.countDown();}
        }))throw new IllegalStateException("worker stopped");
        boolean interrupted=false;
        for(;;)try{latch.await();break;}catch(InterruptedException e){interrupted=true;}
        if(interrupted)Thread.currentThread().interrupt();
    }
    void check(){
        if(failure!=null)throw new IllegalStateException("LSFG worker "+failure);
    }
    boolean split(){return worker!=null;}
    boolean canCapture(){return canCapture(false);}
    boolean canCapture(boolean shallow){
        int limit=shallow?1:2;
        if(queued.get()<limit)return true;
        // Arm then recheck so a completion between the checks cannot be lost.
        waiting.set(true);
        if(queued.get()<limit){waiting.set(false);return true;}
        blocked++;return false;
    }
    void feed(int image,long pts,boolean prime){
        check();
        if(worker==null){engine.feed(image,pts,prime);return;}
        long ready=glFenceSync(GL_SYNC_GPU_COMMANDS_COMPLETE,0);
        if(ready==0)glFinish();else glFlush();
        int n=queued.incrementAndGet();
        highWater=Math.max(highWater,n);
        if(!worker.post(()->{
            try{
                if(ready!=0){
                    glWaitSync(ready,0,GL_TIMEOUT_IGNORED);
                    glDeleteSync(ready);
                }
                if(!closing && failure==null)engine.feed(image,pts,prime);
            }catch(RuntimeException|LinkageError|OutOfMemoryError e){failure=e;}
            finally{
                queued.decrementAndGet();
                if(waiting.getAndSet(false) && !closing)wake.run();
            }
        })){
            queued.decrementAndGet();
            if(ready!=0)glDeleteSync(ready);
            throw new IllegalStateException("worker refused job");
        }
    }
    int midpoint(long end,int ordinal){check();return engine.midpoint(end,ordinal);}
    void releaseMidpoint(){engine.releaseMidpoint();}
    void late(){engine.late();}
    long lastJobUs(){return engine.lastJobUs;}
    int published(){return engine.lastPublished;}
    int hits(){return engine.lastUsed;}
    int misses(){return engine.lastMissing;}
    String stats(){
        String s=engine.stats()+" qMax="+highWater+" qFull="+blocked;
        highWater=queued.get();blocked=0;return s;
    }
    private void stopWorker(){
        closing=true;
        joinCommand(()->{
            try{
                if(engine!=null)engine.close();
                if(fb[0]!=0)glDeleteFramebuffers(1,fb,0);
            }finally{
                eglMakeCurrent(display,EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT);
                if(offscreen!=EGL_NO_SURFACE)eglDestroySurface(display,offscreen);
                if(own!=EGL_NO_CONTEXT)eglDestroyContext(display,own);
                eglReleaseThread();
            }
        });
        thread.quitSafely();worker=null;
    }
    boolean restart(){
        if(!split())return false;
        joinCommand(()->{}); // drain the last pair before the new first-frame prime
        if(failure!=null)return false;
        engine.discardPublished();
        highWater=blocked=0;
        return true;
    }
    void close(){
        if(worker!=null){glFinish();stopWorker();}else engine.close();
    }
}
