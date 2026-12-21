package cn.filmflow.lab;
public class RefreshTrialTest {
    public static void main(String[] args){
        RefreshTrial t=new RefreshTrial();
        t.reset(new float[]{60,165,0,120,90});
        assert t.max==165 && t.alternate==4 && t.stage==1;
        for(int i=0;i<11;i++)assert !t.advance(60,60);
        assert !t.advance(120,120) && t.low==0;
        for(int i=0;i<11;i++)assert !t.advance(120,60);
        assert t.advance(120,60) && t.stage==2;
        for(int i=0;i<11;i++)assert !t.advance(60,60);
        assert t.advance(60,60) && t.stage==3;
        for(int i=0;i<30;i++)assert !t.advance(60,60);
        t.reset(null);assert t.stage==0 && t.max==0;
        t.reset(new float[]{60,0});assert t.stage==0;
        System.out.println("Refresh stages, hold, fallback and reset OK");
    }
}
