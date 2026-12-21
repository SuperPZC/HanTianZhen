package cn.filmflow.lab;
public class DiagWindowTest {
    public static void main(String[] args){
        DiagWindow d=new DiagWindow();
        assert d.p95()==-1;
        for(int i=0;i<19;i++)d.add(16667);
        d.add(60000);
        assert d.p95()==17;
        String s=d.take("gap");
        assert s.contains("gapN=20")&&s.contains("gapMaxUs=60000")&&s.contains("gapOver40=1");
        assert d.p95()==-1;
        d.add(-1);d.add(800001);
        assert d.p95()==500&&d.take("x").contains("xN=1");
        assert DiagWindow.rate(75,1500000)==50 && DiagWindow.rate(0,0)==0;
        System.out.println("Diagnostic timing windows OK");
    }
}
