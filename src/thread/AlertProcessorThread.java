package thread;

import exception.DataStorageException;
import java.util.HashSet;
import java.util.Set;
import manager.ParkingManager;
import model.OverstayAlert;

/**
 * Consumer thread in the producer-consumer alert pipeline.
 * Waits on AlertQueue via guarded wait()/notifyAll(), processes overstay alerts safely
 * into MySQL and MonitorLog, and never interrupts interactive console input.
 */
public class AlertProcessorThread implements Runnable {

    private final AlertQueue alertQueue;
    private final ParkingManager parkingManager;
    private final MonitorLog monitorLog;
    private final Set<String> processedTicketIds;
    private volatile boolean running;
    private Thread consumerThread;

    public AlertProcessorThread(
            AlertQueue alertQueue,
            ParkingManager parkingManager,
            MonitorLog monitorLog) {
        this.alertQueue = alertQueue;
        this.parkingManager = parkingManager;
        this.monitorLog = monitorLog;
        this.processedTicketIds = new HashSet<>();
        this.running = false;
    }

    public synchronized void startProcessor() {
        if (running) {
            return;
        }
        running = true;
        consumerThread = new Thread(this, "SmartPark-AlertConsumer");
        consumerThread.setDaemon(true);
        consumerThread.start();
    }

    @Override
    public void run() {
        try {
            while (running && !Thread.currentThread().isInterrupted()) {
                OverstayAlert alert = alertQueue.dequeue();
                if (alert == null) {
                    // Shutdown requested and queue is drained
                    break;
                }
                processAlertSafely(alert);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            running = false;
        }
    }

    private void processAlertSafely(OverstayAlert alert) {
        synchronized (processedTicketIds) {
            if (processedTicketIds.contains(alert.getTicketId())) {
                return;
            }
        }
        try {
            boolean recorded = parkingManager.processOverstayAlertFromConsumer(alert);
            synchronized (processedTicketIds) {
                processedTicketIds.add(alert.getTicketId());
            }
            if (recorded) {
                monitorLog.recordAlert(alert);
            }
        } catch (DataStorageException ignored) {
            // Keep consumer thread alive; next monitor scan can retry if DB was temporarily busy
        }
    }

    public void stopProcessor() {
        running = false;
        alertQueue.requestShutdown();
        if (consumerThread != null) {
            try {
                consumerThread.join(2000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (consumerThread.isAlive()) {
                consumerThread.interrupt();
                try {
                    consumerThread.join(1000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }
    }

    public boolean isRunning() {
        return running && consumerThread != null && consumerThread.isAlive();
    }

    public String getThreadStateName() {
        if (consumerThread == null) {
            return "NOT_STARTED";
        }
        return consumerThread.getState().name();
    }
}
