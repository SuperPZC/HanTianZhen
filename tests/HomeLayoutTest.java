package cn.filmflow.lab;
public class HomeLayoutTest {
    public static void main(String[] args){
        assert HomeLayout.wide(1200,752,752);
        assert HomeLayout.wide(840,600,600);
        assert !HomeLayout.wide(752,1200,752);
        assert !HomeLayout.wide(910,410,410);
        assert !HomeLayout.wide(700,620,620);
        System.out.println("Phone, tablet and split windows OK");
    }
}
