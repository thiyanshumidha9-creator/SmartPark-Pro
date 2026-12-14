package model;

import java.time.LocalDateTime;
import util.DateTimeHelper;

/**
 * Represents a persistent operational activity log entry stored in MySQL and exported to text files.
 */
public class ActivityLog {

    private final int logId;
    private final String activityType;
    private final String vehicleNumber;
    private final String description;
    private final LocalDateTime activityTimestamp;

    public ActivityLog(
            int logId,
            String activityType,
            String vehicleNumber,
            String description,
            LocalDateTime activityTimestamp) {
        this.logId = logId;
        this.activityType = activityType;
        this.vehicleNumber = vehicleNumber;
        this.description = description;
        this.activityTimestamp = activityTimestamp != null ? activityTimestamp : LocalDateTime.now();
    }

    public ActivityLog(String activityType, String vehicleNumber, String description) {
        this(0, activityType, vehicleNumber, description, LocalDateTime.now());
    }

    public int getLogId() {
        return logId;
    }

    public String getActivityType() {
        return activityType;
    }

    public String getVehicleNumber() {
        return vehicleNumber;
    }

    public String getDescription() {
        return description;
    }

    public LocalDateTime getActivityTimestamp() {
        return activityTimestamp;
    }

    public String toExportLine() {
        String vehicleCol = (vehicleNumber == null || vehicleNumber.isEmpty()) ? "-" : vehicleNumber;
        return String.format("[%s] %-20s | %-12s | %s",
                DateTimeHelper.format(activityTimestamp),
                activityType,
                vehicleCol,
                description);
    }

    @Override
    public String toString() {
        return toExportLine();
    }
}
