package cn.epicmc.foundry.api.mechanical;

/** Thread-safe handle for one loaded lifetime. Detached handles stay inert. */
public interface MechanicalPort {
    enum State { DETACHED, STOPPED, OVERLOADED, RUNNING }

    record Status(State state, long wind, long manual, long demand) {
        public long capacity() { return wind + manual; }
        public boolean running() { return state == State.RUNNING; }
    }

    MechanicalPart part();
    Status status();

    /** Renew a wind sample (0 to rating). Zero stops this source immediately. */
    boolean setWind(int output);

    /** Start one pulse. Reject repeated turns until the pulse ends. */
    boolean turn();

    /** Request 0 to rated load. Zero disengages this machine. */
    boolean setDemand(int demand);

    /** True only for a loaded, engaged consumer on a running network. */
    boolean powered();
}
