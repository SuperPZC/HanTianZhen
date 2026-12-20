package cn.filmflow.lab;

import static android.opengl.GLES30.*;

/** Optional elapsed GPU time for this app's graphics pass, not device utilization. */
final class GpuTimer {
    private static final int TIME_ELAPSED=0x88BF, DISJOINT=0x8FBB;
    private final int[] value={0};
    private int id,frame,count;
    private long total;
    private boolean pending,running;
    void create(){
        String extensions=glGetString(GL_EXTENSIONS);
        if(extensions!=null && (" "+extensions+" ").contains(" GL_EXT_disjoint_timer_query ")){
            glGenQueries(1,value,0);
            if(glGetError()==GL_NO_ERROR)id=value[0];
        }
        SessionLog.event("GL elapsed timer available="+(id!=0));
    }
    private boolean valid(){
        int error=glGetError();
        if(error==GL_NO_ERROR)return true;
        SessionLog.event("timer disabled gl="+error);
        id=0;return false;
    }
    void begin(){
        if(id==0)return;
        if(pending){
            glGetQueryObjectuiv(id,GL_QUERY_RESULT_AVAILABLE,value,0);
            if(!valid()||value[0]==0)return;
            glGetIntegerv(DISJOINT,value,0);
            if(!valid())return;
            if(value[0]==0){
                glGetQueryObjectuiv(id,GL_QUERY_RESULT,value,0);
                if(!valid())return;
                if(value[0]>0 && value[0]<500_000_000){total+=value[0];count++;}
            }
            pending=false;
        }
        if(frame++%5!=0)return;
        glBeginQuery(TIME_ELAPSED,id);
        running=valid();
    }
    void end(){
        if(!running)return;
        running=false;
        glEndQuery(TIME_ELAPSED);pending=valid();
    }
    long takeUs(){
        long elapsed=count>0?total/1000/count:-1;
        count=0;total=0;
        return elapsed;
    }
}
