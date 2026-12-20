package cn.filmflow.lab;
public class FramePacerTest {
    public static void main(String[] args){
        assert FramePacer.preferred(new float[]{60,100,120},120,0)==100;
        assert FramePacer.preferred(new float[]{60,120},120,0)==120;
        FramePacer.RefreshRetry retry=new FramePacer.RefreshRetry();
        assert !retry.due(60,60) && !retry.due(60,60);
        assert !retry.due(60,120);
        assert !retry.due(60,60) && !retry.due(60,60) && retry.due(60,60);
        for(int i=0;i<300;i++)assert !retry.due(60,60);
        retry.reset();
        assert !retry.due(120,120) && !retry.due(60,60) && !retry.due(60,60) && retry.due(60,60);
        System.out.println("One-shot refresh retry OK");
        float[] tablet={60,165,144,120,90};
        assert FramePacer.movieDoubleRate(tablet,60)==165;
        assert FramePacer.movieDoubleRate(new float[]{60,100,165},120)==100;
        assert FramePacer.movieDoubleRate(new float[]{60},60)==60;
        FramePacer high=new FramePacer();
        for(int i=0;i<1650;i++){
            long t=1000000000L+Math.round(i*1e9/165);
            assert high.due(t,t+12000000,165,true,165);
        }
        assert high.missed==0;
        assert FramePacer.playbackRate(tablet,60,2,0)==120;
        assert FramePacer.playbackRate(tablet,120,2,50)==120;
        assert FramePacer.playbackRate(tablet,60,3,0)==120;
        assert FramePacer.playbackRate(new float[]{60,120,150},120,3,0)==150;
        assert FramePacer.modeIndex(tablet,0,120)==3;
        assert FramePacer.modeIndex(new float[]{0,60,120,120},3,120)==3;
        assert FramePacer.modeIndex(new float[]{0,60},1,120)==-1;
        assert FramePacer.modeIndex(new float[]{0,60},1,0)==-1;
        assert FramePacer.playbackRate(tablet,60,2,30)==60;
        assert FramePacer.playbackRate(new float[]{60,100,120},60,2,0)==100;
        assert FramePacer.playbackRate(new float[]{60},60,2,0)==60;
        for(int cap:new int[]{30,48,50,60,72,90,100,120,144}){
            for(int refresh:new int[]{60,90,100,120,144}){
                for(boolean sync:new boolean[]{false,true}){
                    FramePacer paced=new FramePacer();
                    int count=0;
                    for(int i=0;i<refresh*10;i++){
                        long now=2_000_000_000L+Math.round(i*1e9/refresh);
                        if(paced.due(now,now+16_666_667,refresh,sync,cap))count++;
                    }
                    assert Math.abs(count-10*Math.min(cap,refresh))<=1:refresh+"Hz cap "+cap+" got "+count;
                }
            }
        }
        System.out.println("90 cap/refresh/sync combinations OK");
        for(double hz:new double[]{50,59.94,60,90,100,120,144,150}){
            FramePacer p=new FramePacer();
            int output=0,prior=-1,spacing=(int)Math.round(hz/FramePacer.target(hz,0));
            long prev=0;
            for(int i=0;i<Math.round(hz*10);i++){
                long frame=2_000_000_000L+Math.round(i*1e9/hz);
                if(p.due(frame,frame+16_666_667,hz,true,0)){
                    if(prior!=-1)assert i-prior==spacing;
                    assert p.sampleUs>prev;
                    prior=i;prev=p.sampleUs;output++;
                }
            }
            assert Math.abs(output-FramePacer.target(hz,0)*10)<2;
            assert p.missed==0;
            System.out.println(hz+" Hz -> "+output/10.0+" scheduled fps");
        }
        FramePacer stable=new FramePacer();
        long prevCycle=0;
        for(int i=0;i<600;i++){
            long stamp=1_000_000_000L+16_666_667L*i;
            assert stable.due(stamp,stamp+(i%2==0?14_000_000:19_000_000),60,true,144);
            if(i>0)assert Math.abs(stable.cycleUs-prevCycle-16667)<=1;
            prevCycle=stable.cycleUs;
        }
        FramePacer p=new FramePacer();
        assert p.due(1000000000,1020000000,60,true,0);
        assert p.due(1066666667,1086666667,60,true,0);
        assert p.missed==3;
        assert !p.due(1066666667,1086666667,60,true,0);
        assert p.due(1083333333,1103333333,60,false,0);
        System.out.println("VSync refresh and missed frames OK");
    }
}
