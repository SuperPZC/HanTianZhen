package cn.filmflow.lab;
public class WarmKeyTest {
 public static void main(String[] args){
    CaptureSize a=new CaptureSize(2400,1504,1080), b=new CaptureSize(2400,1504,CaptureSize.NATIVE);
    assert a.width==1722&&a.height==1080;
    assert b.width==2400&&b.height==1504;
    WarmKey k=new WarmKey(b.width,b.height,75,3);
    WarmKey four=new WarmKey(2400,1504,50,2,true);
    assert !four.matchesEngine(new WarmKey(2400,1504,50,2,false));
    assert four.matchesEngine(new WarmKey(2400,1504,50,2,true));
    assert k.matches(2400,1504,75,3);
    assert !k.matches(1504,2400,75,3)&&!k.matches(1722,1080,75,3);
    assert !k.matches(2400,1504,50,3)&&!k.matches(2400,1504,75,2);
    System.out.println("Capture geometry and prewarm configuration guards OK");
 }
}
