package cn.filmflow.lab;
public class DoubleGuardTest {
    public static void main(String[] args){
        DoubleGuard g=new DoubleGuard();
        assert g.flow(2400,1504,60,2,true)==60;
        assert g.flow(2400,1504,75,2,true)==75;
        assert g.flow(2400,1504,50,2,true)==50;
        assert DoubleGuard.buffer(2,false,2400,1504,60,true)==100000;
        assert DoubleGuard.buffer(2,true,2400,1504,60,true)==100000;
        assert DoubleGuard.buffer(2,true,2400,1504,50,true)==80000;
        assert DoubleGuard.buffer(2,true,2400,1504,75,true)==100000;
        assert DoubleGuard.buffer(2,false,2400,1504,50,true)==80000;
        assert DoubleGuard.swapped(1200,2670,2670,1200);
        assert !DoubleGuard.swapped(1200,2670,2600,1200);
        for(int i=1;i<5;i++)assert g.sample(2400,1504,75,i,1000000,45800,21,1,25,21)==75;
        assert g.sample(2400,1504,75,5,1000000,45800,21,1,25,21)==60;
        assert g.flow(2400,1504,75,2,true)==60;
        assert g.flow(1504,2400,75,2,true)==75;
        assert g.flow(2400,1504,75,3,true)==75;
        assert g.flow(2400,1504,50,2,true)==50;
        for(int i=2;i<20;i++)assert g.sample(2400,1504,60,i,1000000,41000,23,22,2,46)==60;
        for(int i=2;i<6;i++)g.sample(2400,1504,60,i,1000000,42000,21,2,24,23);
        assert g.flow(2400,1504,75,2,true)==50;
        assert g.flow(2400,1504,60,2,true)==50;
        System.out.println("Double guard thresholds and configuration isolation OK");
    }
}