package org.jackboxcheck.availability.core;

/** No automatic reload after a document could have been visible or interacted with. */
public final class RecoveryPolicy {
    private boolean exposed, online=true, fatal;
    private int retries;
    private long retryAt=-1, restoredAt=-1;
    public void documentVisible() { exposed=true; retryAt=-1; }
    public void interaction() { documentVisible(); }
    public void terminalError() { fatal=true; retryAt=-1; }
    public boolean exposed() { return exposed; }
    public boolean mayOfferReserve() { return !exposed; }
    public boolean canAutoRetry() { return !fatal && !exposed && online && retries<2; }
    public long temporaryInitialError(long now) {
        if (!canAutoRetry() || retryAt>=0) return -1;
        long delay = retries==0?1000:3000;
        retries++; retryAt=now+delay;
        return delay;
    }
    public boolean takeRetry(long now) {
        if (retryAt<0 || now<retryAt || exposed || fatal || !online) return false;
        retryAt=-1;
        return true;
    }
    public void cancelRetry() { retryAt=-1; }
    /** Returns true only for the transition from offline to an available network. */
    public boolean network(boolean available,long now) {
        boolean restored=!online && available;
        online=available;
        if (!available) { retryAt=-1; restoredAt=-1; }
        else if (restored) restoredAt=now;
        return restored;
    }
    public boolean online() { return online; }
    public boolean recoveryReminderDue(long now) { return restoredAt>=0 && now-restoredAt>=8000; }
}
