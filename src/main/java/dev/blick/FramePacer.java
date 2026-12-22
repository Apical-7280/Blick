package dev.blick;

/** Phase-lock a faster display to the requested video cadence, without a timer thread.
 * When the game has no spare renders, present immediately. A full queue also bypasses pacing. */
final class FramePacer {
    private long last,interval,due,period;
    void reset(){last=interval=due=period=0;}

    boolean ready(int fps,long now){
        long gap=now-last;
        last=now;
        if(interval==0 || gap<=0 || gap>100_000_000L){
            interval=gap>0 && gap<=100_000_000L?gap:0;
            due=0;
        }else interval+=(gap-interval)/12;
        long step=1_000_000_000L/fps;
        if(step!=period){period=step;due=0;}
        return due==0 || interval*3>=period*2 || now>=due;
    }

    void shown(long now,long readyAt){
        if(interval*3>=period*2 || due==0 || Math.abs(due-now)>period){
            due=now+period;
            return;
        }
        // Absorb sub-render jitter, but discard accumulated lateness after a dropped frame.
        due=Math.max(now-interval,Math.min(now,due))+period;
        // Do not retain the worst network hiccup as permanent display latency.
        // Pay back surplus queue time in small fractions of one render.
        long spare=now-readyAt-interval;
        if(spare>0)due-=Math.min(period/30,spare/8);
    }
}
