package cn.filmflow.lab;

/** Display policy only. The diagnostic log remains independent of the chosen view. */
final class HudMetrics {
    static final int OFF=0, BRIEF=1, FULL=2;
    static final class Hardware {
        final String gpu,details;
        Hardware(String gpu,String details){this.gpu=gpu;this.details=details;}
    }
    static final Hardware EMPTY=new Hardware("—","");
    static int mode(int setting,boolean legacy){
        return setting>=OFF && setting<=FULL?setting:(legacy?FULL:OFF);
    }
    private String brief="",full="";
    void clear(){brief=full="";}
    void update(Hardware hw,int midpoints,int changes,String timing,String job){
        String count="插值 "+midpoints+" 次/秒";
        brief="GPU "+hw.gpu+"\n"+count+"\n插帧任务 "+job;
        full=count+"\n变化 "+changes+" FPS"+
            (hw.details.isEmpty()?"":"\n"+hw.details)+"\n"+timing+
            (job.equals("—")?"":"\n插帧任务 "+job);
    }
    String details(int mode){return mode==BRIEF?brief:mode==FULL?full:"";}
    static int rows(String text){
        int lines=1;
        for(int i=0;i<text.length();i++)if(text.charAt(i)=='\n')lines++;
        return lines;
    }
}
