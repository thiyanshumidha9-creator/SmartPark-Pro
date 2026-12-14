package thread;

import java.util.ArrayList;
import manager.ParkingManager;
import model.AvailabilitySnapshot;
import model.OverstayAlert;
import util.ParkingConstants;

/**
 * Background monitor & producer thread.
 * Periodically captures parking availability snapshots into MonitorLog and
 * produces OverstayAlert items into AlertQueue for AlertProcessorThread to consume.
 * Never prints over interactive console prompts or releases overstay vehicles.
 */
public class ParkingMonitor implements Runnable {

    private final ParkingManager parkingManager;
    private final MonitorLog monitorLog;
    private final AlertQueue alertQueue;
    private final long intervalMs;
    private volatile boolean running;
    private Thread monitorThread;

    public ParkingMonitor(ParkingManager parkingManager, MonitorLog monitorLog) {
        this(parkingManager, monitorLog, new AlertQueue(20), ParkingConstants.MONITOR_INTERVAL_MS);
    }

    public ParkingMonitor(ParkingManager parkingManager, MonitorLog monitorLog, AlertQueue alertQueue) {
        this(parkingManager, monitorLog, alertQueue, ParkingConstants.MONITOR_INTERVAL_MS);
    }

    public ParkingMonitor(
            ParkingManager parkingManager,
            MonitorLog monitorLog,
            AlertQueue alertQueue,
            long intervalMs) {
        this.parkingManager = parkingManager;
        this.monitorLog = monitorLog;
        this.alertQueue = alertQueue;
        this.intervalMs = Math.max(50L, intervalMs);
        this.running = false;
    }

    public synchronized void startMonitor() {
        if (running) {
            return;
        }
        running = true;
        monitorThread = new Thread(this, "SmartPark-MonitorProducer");
        monitorThread.setDaemon(true);
        monitorThread.start();
    }

    @Override
    public void run() {
        while (running && !Thread.currentThread().isInterrupted()) {
            AvailabilitySnapshot snapshot = parkingManager.getAvailabilitySnapshot();
            monitorLog.recordSnapshot(snapshot);

            ArrayList<OverstayAlert> pendingAlerts = parkingManager.scanPendingOverstayAlerts();
            for (OverstayAlert alert : pendingAlerts) {
                if (!running || Thread.currentThread().isInterrupted()) {
                    break;
                }
                try {
                    alertQueue.enqueue(alert);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }

            try {
                Thread.sleep(intervalMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        running = false;
    }

    public void stopMonitor() {
        running = false;
        alertQueue.requestShutdown();
        if (monitorThread != null) {
            monitorThread.interrupt();
            try {
                monitorThread.join(2000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    public boolean isRunning() {
        return running && monitorThread != null && monitorThread.isAlive();
    }

    public String getThreadStateName() {
        if (monitorThread == null) {
            return "NOT_STARTED";
        }
        return monitorThread.getState().name();
    }
}
