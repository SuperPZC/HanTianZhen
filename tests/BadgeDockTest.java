package cn.filmflow.lab;
public class BadgeDockTest {
    public static void main(String[] args){
        BadgeDock d=new BadgeDock();
        for(int width:new int[]{360,800,1200})for(int height:new int[]{360,800,1200})
        for(int i=0;i<=100;i++)for(int j=0;j<=100;j++){
            d.place(width,height,i/100f,j/100f,72,64,38,26);
            assert d.x>=0&&d.y>=0&&d.x+72<=width&&d.y+64<=height;
            assert d.l+d.r==34&&d.t+d.b==38;
            assert d.x+d.l==0||d.y+d.t==0||d.x+72-d.r==width||d.y+64-d.b==height;
        }
        System.out.println("Compact badge geometry OK");
    }
}
