package thread;

import java.util.ArrayList;
import java.util.LinkedList;
import model.AvailabilitySnapshot;
import model.OverstayAlert;
import util.ParkingConstants;

/**
 * Thread-safe bounded log populated by ParkingMonitor and AlertProcessorThread.
 * Uses synchronized methods and StringBuffer so console input is never interrupted.
 */
public class MonitorLog {

    private final LinkedList<String> entries;
    private final LinkedList<OverstayAlert> processedAlerts;
    private final StringBuffer logBuffer;
    private AvailabilitySnapshot latestSnapshot;
    private int totalChecks;
    private int totalAlertsProcessed;

    public MonitorLog() {
        this.entries = new LinkedList<>();
        this.processedAlerts = new LinkedList<>();
        this.logBuffer = new StringBuffer();
        this.latestSnapshot = null;
        this.totalChecks = 0;
        this.totalAlertsProcessed = 0;
    }

    public synchronized void recordSnapshot(AvailabilitySnapshot snapshot) {
        if (snapshot == null) {
            return;
        }
        this.latestSnapshot = snapshot;
        this.totalChecks++;

        String line = snapshot.toCompactLine();
        if (entries.size() >= ParkingConstants.MAX_MONITOR_LOG_ENTRIES) {
            entries.removeFirst();
        }
        entries.addLast(line);
        logBuffer.append(line).append('\n');
    }

    public synchronized AvailabilitySnapshot getLatestSnapshot() {
        return latestSnapshot;
    }

    public synchronized int getTotalChecks() {
        return totalChecks;
    }

    public synchronized ArrayList<String> getRecentEntries() {
        return new ArrayList<>(entries);
    }

    public synchronized String getLogText() {
        return logBuffer.toString();
    }

    public synchronized void recordAlert(OverstayAlert alert) {
        if (alert == null) {
            return;
        }
        this.totalAlertsProcessed++;
        if (processedAlerts.size() >= ParkingConstants.MAX_MONITOR_LOG_ENTRIES) {
            processedAlerts.removeFirst();
        }
        processedAlerts.addLast(alert);
        logBuffer.append(alert.toString()).append('\n');
    }

    public synchronized int getTotalAlertsProcessed() {
        return totalAlertsProcessed;
    }

    public synchronized ArrayList<OverstayAlert> getProcessedAlerts() {
        return new ArrayList<>(processedAlerts);
    }
}
