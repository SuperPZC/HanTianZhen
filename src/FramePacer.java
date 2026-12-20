package cn.filmflow.lab;

/** Quantize to physical display cycles, avoiding accumulating deadlines when late. */
final class FramePacer {
    private long next,lastFrame,lead;
    private boolean sync;
    private double rate;
    private int lastMode;
    long sampleUs,cycleUs;
    int missed;
    static double target(double hz,int mode){
        if(mode>0)return Math.min(mode,hz);
        // Prefer steady integer refresh ratios. 90/144 Hz -> 45/48; 100 Hz -> 50.
        int cycles=Math.max(1,(int)Math.ceil(hz/60.5));
        double exact=hz/cycles;
        return exact>=44 ? exact:Math.min(hz,60);
    }
    static float preferred(float[] hz,float current,int mode){
        // 25 fps material: request an exact multiple of 50 where available.
        for(int fps:mode>0?new int[]{mode}:new int[]{50,60}){
            float best=Float.MAX_VALUE;
            for(float h:hz)if(h>=fps-.5f && Math.abs(h-Math.round(h/fps)*fps)<.6){
                if(Math.abs(h-current)<.6)return current;
                best=Math.min(h,best);
            }
            if(best!=Float.MAX_VALUE)return best;
        }
        // A high explicit target may require moving up from a power-saving mode.
        if(current<mode-.5f){
            float best=0;
            for(float h:hz)best=Math.max(h,best);
            return Math.max(current,best);
        }
        return current;
    }
    // Retry once after three consecutive low-rate samples, not on mode changes
    // that occur during pipeline setup. Reset only when the session changes.
    static final class RefreshRetry {
        private int low;
        private boolean tried;
        void reset(){low=0;tried=false;}
        boolean due(float hz,float modeHz){
            if(tried)return false;
            if(hz<=0 || modeHz<=0 || hz>61 || modeHz>61){low=0;return false;}
            if(++low<3)return false;
            tried=true;
            return true;
        }
    }
    static float movieDoubleRate(float[] modes,float current){
        // Prefer an integer multiple of 50. Otherwise minimize display-time
        // quantization on panels that advertise a 165 Hz mode.
        for(int ideal:new int[]{100,150,50,165,144,120,90})
            for(float mode:modes)if(Math.abs(mode-ideal)<.6f)return mode;
        return playbackRate(modes,current,2,0);
    }
    static float playbackRate(float[] modes,float current,int multiplier,int cap){
        // Fixed 2x is tuned for 25 fps. Keep the request stable across temporary
        // downshifts. 120 Hz also accommodates 24 and 30 fps movies well.
        if(multiplier==2 && (cap==0 || cap>=50)){
            for(int ideal:new int[]{100,150,50,120,144,90})
                for(float mode:modes)if(Math.abs(mode-ideal)<.6f)return mode;
        }
        if(multiplier==3 && cap==0){
            for(int ideal:new int[]{150,75,120,144,90})
                for(float mode:modes)if(Math.abs(mode-ideal)<.6f)return mode;
        }
        return preferred(modes,current,multiplier!=0 && cap==0?25*multiplier:cap);
    }
    // Only use a mode that survived the current-resolution filter. A device
    // can advertise more than one mode for a refresh rate (prefer the active one).
    static int modeIndex(float[] modes,int currentIndex,float requested){
        if(requested<=0)return -1;
        if(currentIndex>=0 && currentIndex<modes.length && Math.abs(modes[currentIndex]-requested)<.3f)
            return currentIndex;
        for(int i=0;i<modes.length;i++)if(Math.abs(modes[i]-requested)<.3f)return i;
        return -1;
    }
    void reset(){next=lastFrame=lead=0;missed=0;}
    boolean due(long frame,long presentation,double hz,boolean vsync,int mode){
        if(hz<20||hz>300)hz=60;
        double desired=target(hz,mode);
        if(lastFrame!=0 && frame<=lastFrame)return false;
        boolean restart=next==0||frame-lastFrame>250_000_000||Math.abs(rate-desired)>.2||sync!=vsync||mode!=lastMode;
        lastFrame=frame;rate=desired;sync=vsync;lastMode=mode;
        long interval=Math.round(1e9/desired);
        if(restart){
            next=frame;
            lead=Math.max(0,Math.min(70_000_000L,presentation-frame));
        }
        long tolerance=vsync?Math.round(.42e9/hz):1_000_000;
        if(frame+tolerance<next)return false;
        long skipped=Math.max(0,(frame-next+tolerance)/interval);
        missed+=skipped;
        long ideal=next+interval*skipped;
        next=ideal+interval;
        // The compositor's preferred timeline includes scanout latency. Subtract
        // the normal lead to put it on the same clock as captured source times.
        long t=vsync?ideal+Math.max(-2_000_000,Math.min(2_000_000,presentation-lead-frame)):frame;
        // A fixed-phase video stream should not follow small changes in
        // compositor lead. Still use actual callbacks and skip missed cycles.
        cycleUs=ideal/1000;
        sampleUs=t/1000;
        return true;
    }
}
