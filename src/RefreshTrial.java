package cn.filmflow.lab;

final class RefreshTrial {
    int stage, low, alternate;
    float max, alternateHz;
    void reset(float[] rates){
        stage=low=0;alternate=-1;max=alternateHz=0;
        if(rates==null)return;
        for(int i=0;i<rates.length;i++){
            float r=rates[i];
            if(r<75 || r>300)continue;
            max=Math.max(max,r);
            if(alternate<0 || r<alternateHz){alternate=i;alternateHz=r;}
        }
        if(max>0)stage=1;
    }
    boolean advance(float mode,int callbacks){
        if(stage==0||stage==3)return false;
        if(mode>=74 && callbacks>=74){low=0;return false;}
        if(++low<12)return false;
        low=0;stage++;return true;
    }
}
