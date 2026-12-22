package dev.blick;

/** Monotonic fractional frame budget. Carry a late render forward, never a long pause. */
final class FrameClock {
    private static final long SECOND=1_000_000_000L;
    private final int burst;
    private long next;
    private int rate;

    FrameClock(int burst){
        if(burst<1)throw new IllegalArgumentException("burst");
        this.burst=burst;
    }

    boolean ready(int fps,long now){
        return fps>0 && (rate==0 || now-next>=-(burst-1)*SECOND/fps);
    }

    void take(int fps,long now){
        long period=SECOND/fps;
        if(rate==0 || now-next>4*period)next=now;
        else if(now-next>period)next=now-period;
        rate=fps;
        next+=period;
    }

    void reset(){rate=0;}

    static boolean valid(int fps){return fps==20 || fps==30 || fps==45 || fps==60 || fps==90 || fps==120;}
    static boolean validOrbit(int fps){return fps==0 || fps==10 || valid(fps);}
}
