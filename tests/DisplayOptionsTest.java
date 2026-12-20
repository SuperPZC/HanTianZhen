package cn.filmflow.lab;

public final class DisplayOptionsTest {
    private static void size(int w,int h,int limit,int expectedW,int expectedH){
        CaptureSize normal=new CaptureSize(w,h,limit),rotated=new CaptureSize(h,w,limit);
        assert normal.width==expectedW && normal.height==expectedH:normal.width+"x"+normal.height;
        assert rotated.width==expectedH && rotated.height==expectedW;
    }
    public static void main(String[] args){
        size(2400,1504,1080,1722,1080);
        size(2400,1504,CaptureSize.NATIVE,2400,1504);
        size(2560,1600,CaptureSize.NATIVE,2560,1600);
        size(3200,2000,CaptureSize.NATIVE,3200,2000);
        size(3840,2160,CaptureSize.NATIVE,3840,2160);
        size(1080,2400,CaptureSize.NATIVE,1080,2400);
        size(1440,3120,CaptureSize.NATIVE,1440,3120);
        size(5120,2880,CaptureSize.NATIVE,3840,2160);
        size(8192,2048,CaptureSize.NATIVE,4096,1024);
        size(3000,3000,CaptureSize.NATIVE,2730,2730);
        size(3200,1440,CaptureSize.NATIVE,3200,1440);
        size(720,405,CaptureSize.NATIVE,720,404);
        size(1920,1080,900,1600,900);
        int[] limits={720,900,1080,CaptureSize.NATIVE};
        for(int w=400;w<8200;w+=53)for(int h=340;h<5000;h+=37)for(int limit:limits){
            CaptureSize c=new CaptureSize(w,h,limit);
            assert c.width<=w && c.height<=h && (c.width|c.height)%2==0;
            assert Math.max(c.width,c.height)<=(limit==CaptureSize.NATIVE?CaptureSize.MAX_LONG:limit*16/9);
            assert Math.min(c.width,c.height)<=(limit==CaptureSize.NATIVE?CaptureSize.MAX_SHORT:limit);
            assert (long)c.width*c.height<=CaptureSize.MAX_PIXELS;
            if(limit==CaptureSize.NATIVE && w<=4096 && h<=4096 && Math.min(w,h)<=2730 && (long)w*h<=CaptureSize.MAX_PIXELS){
                assert c.width==(w&~1) && c.height==(h&~1);
            }
        }
        assert HudMetrics.mode(-1,true)==HudMetrics.FULL;
        assert HudMetrics.mode(-1,false)==HudMetrics.OFF;
        assert HudMetrics.mode(1,true)==HudMetrics.BRIEF;
        HudMetrics m=new HudMetrics();
        m.update(new HudMetrics.Hardware("59%","cpu\nGPU 59%\ntemp\nthermal"),25,48,"submit\ncompose","23.1 ms");
        assert m.details(HudMetrics.OFF).isEmpty();
        assert m.details(HudMetrics.BRIEF).equals("GPU 59%\n插值 25 次/秒\n插帧任务 23.1 ms");
        assert HudMetrics.rows(m.details(HudMetrics.FULL))==9;
        assert m.details(HudMetrics.FULL).endsWith("插帧任务 23.1 ms");
        assert m.details(HudMetrics.FULL).contains("变化 48 FPS");
        m.update(HudMetrics.EMPTY,0,1,"submit\ncompose","—");
        assert m.details(HudMetrics.BRIEF).equals("GPU —\n插值 0 次/秒\n插帧任务 —");
        m.clear();
        assert m.details(HudMetrics.FULL).isEmpty() && m.details(HudMetrics.BRIEF).isEmpty();
        System.out.println("Capture limits, rotation, monitor modes and migration OK");
    }
}
