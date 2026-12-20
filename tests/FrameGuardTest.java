package cn.filmflow.lab;
import java.nio.ByteBuffer;

public final class FrameGuardTest {
    static ByteBuffer grid(int value){
        ByteBuffer pixels=ByteBuffer.allocate(FrameGuard.W*FrameGuard.H*4);
        for(int i=0;i<pixels.capacity();i+=4)pixels.put(i,(byte)value);
        return pixels;
    }
    public static void main(String[] args){
        FrameGuard g=new FrameGuard();
        ByteBuffer black=grid(0), light=grid(95), controls=grid(0);
        for(int x=0;x<64*5;x++)controls.put(4*x,(byte)180);
        for(int i=0;i<100;i++)assert g.inspect(controls,40000L*i,true)==FrameGuard.WAIT;
        assert g.inspect(light,4200000,true)==FrameGuard.WAIT;
        assert g.inspect(light,4240000,true)==FrameGuard.WAIT;
        assert g.inspect(black,4280000,true)==FrameGuard.WAIT;
        assert g.inspect(light,4400000,true)==FrameGuard.WAIT;
        assert g.inspect(light,4540000,false)==FrameGuard.WAIT;
        assert g.inspect(light,4700000,true)==FrameGuard.READY;
        for(int i=0;i<=300;i++){
            assert g.inspect(black,4800000+40000L*i,i==0)==FrameGuard.READY;
            assert g.opened && g.bad==i+1;
        }
        assert g.inspect(light,16840000,true)==FrameGuard.READY;
        assert g.bad==0;
        g.clear();
        assert !g.opened && g.inspect(black,16900000,false)==FrameGuard.WAIT;
        ByteBuffer captured=grid(0);
        int[] rgb=new int[64*36];
        for(int y=0;y<36;y++)for(int x=0;x<64;x++){
            int v=(y>8 && y<15 && x%8<4)?230:22;
            rgb[y*64+x]=v*0x10101;
            captured.put(((35-y)*64+x)*4,(byte)(v*.7+12));
        }
        FrameGuard.Badge badge=new FrameGuard.Badge(0,0,1,1,rgb);
        assert badge.matches(captured);
        assert !badge.matches(light) && !badge.matches(controls);
        System.out.println("Frame guard: HUD match, startup, 12 s black transition and resume OK");
    }
}
