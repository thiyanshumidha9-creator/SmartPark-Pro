package model;

import java.time.LocalDateTime;
import util.DateTimeHelper;

/**
 * Represents an overstay alert generated when a parked vehicle reaches 24 hours or more.
 */
public class OverstayAlert {

    private final String ticketId;
    private final String vehicleNumber;
    private final String ownerName;
    private final String slotId;
    private final LocalDateTime entryTime;
    private final long parkedMinutes;
    private final LocalDateTime detectedAt;

    public OverstayAlert(
            String ticketId,
            String vehicleNumber,
            String ownerName,
            String slotId,
            LocalDateTime entryTime,
            long parkedMinutes,
            LocalDateTime detectedAt) {
        this.ticketId = ticketId;
        this.vehicleNumber = vehicleNumber;
        this.ownerName = ownerName;
        this.slotId = slotId;
        this.entryTime = entryTime;
        this.parkedMinutes = parkedMinutes;
        this.detectedAt = detectedAt;
    }

    public String getTicketId() {
        return ticketId;
    }

    public String getVehicleNumber() {
        return vehicleNumber;
    }

    public String getOwnerName() {
        return ownerName;
    }

    public String getSlotId() {
        return slotId;
    }

    public LocalDateTime getEntryTime() {
        return entryTime;
    }

    public long getParkedMinutes() {
        return parkedMinutes;
    }

    public LocalDateTime getDetectedAt() {
        return detectedAt;
    }

    public String getFormattedDuration() {
        return formatMinutes(parkedMinutes);
    }

    public static String formatMinutes(long totalMinutes) {
        long days = totalMinutes / (24 * 60);
        long hours = (totalMinutes % (24 * 60)) / 60;
        long minutes = totalMinutes % 60;
        if (days > 0) {
            return String.format("%dd %dh %dm", days, hours, minutes);
        }
        return String.format("%dh %dm", hours, minutes);
    }

    @Override
    public String toString() {
        return String.format(
                "[OVERSTAY ALERT] Ticket: %s | Vehicle: %s | Owner: %s | Slot: %s | Entry: %s | Duration: %s",
                ticketId,
                vehicleNumber,
                ownerName,
                slotId,
                DateTimeHelper.format(entryTime),
                getFormattedDuration());
    }
}
