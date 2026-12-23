package com.kat.bridge;
import android.app.job.JobParameters;
import android.app.job.JobService;

// v4.13: persisted jobs behind Tailscale auto-start.
//  JOB_VPN_WAIT — required network is a VPN; Android wakes us when a
//                 VPN appears, even if our process was dead.
//  JOB_PERIODIC — 15-min check that re-arms the wait job when the VPN
//                 is down and catches missed connects when it is up.
public class AutoStartJobService extends JobService {
    public boolean onStartJob(JobParameters params) {
        try { AutoStart.onJob(getApplicationContext(), params.getJobId()); }
        catch (Throwable ignored) {}
        return false; // work is quick / handed to a thread
    }
    public boolean onStopJob(JobParameters params) {
        return false; // periodic job reschedules itself; wait job re-armed by AutoStart
    }
}
