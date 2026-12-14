package model;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import util.DateTimeHelper;
import util.ParkingConstants;

/**
 * Represents a parking ticket issued when a vehicle enters a mall slot.
 */
public class ParkingTicket implements Comparable<ParkingTicket> {

    private final String ticketId;
    private final Vehicle vehicle;
    private final ParkingSlot slot;
    private final String attendantName;
    private final LocalDateTime entryTime;
    private LocalDateTime exitTime;
    private boolean active;
    private String parkingStatus;
    private double parkingFee;
    private boolean overstayAlerted;

    public ParkingTicket(
            String ticketId,
            Vehicle vehicle,
            ParkingSlot slot,
            String attendantName,
            LocalDateTime entryTime) {
        this.ticketId = ticketId;
        this.vehicle = vehicle;
        this.slot = slot;
        this.attendantName = attendantName;
        this.entryTime = entryTime;
        this.exitTime = null;
        this.active = true;
        this.parkingStatus = "ACTIVE";
        this.parkingFee = 0.0;
        this.overstayAlerted = false;
    }

    public String getTicketId() {
        return ticketId;
    }

    public Vehicle getVehicle() {
        return vehicle;
    }

    public ParkingSlot getSlot() {
        return slot;
    }

    public String getAttendantName() {
        return attendantName;
    }

    public LocalDateTime getEntryTime() {
        return entryTime;
    }

    public LocalDateTime getExitTime() {
        return exitTime;
    }

    public boolean isActive() {
        return active;
    }

    public String getParkingStatus() {
        return parkingStatus;
    }

    public void setParkingStatus(String parkingStatus) {
        this.parkingStatus = parkingStatus;
        this.active = !"CLOSED".equalsIgnoreCase(parkingStatus);
    }

    public double getParkingFee() {
        return parkingFee;
    }

    public void setParkingFee(double parkingFee) {
        this.parkingFee = parkingFee;
    }

    public boolean isOverstayAlerted() {
        return overstayAlerted;
    }

    public void setOverstayAlerted(boolean overstayAlerted) {
        this.overstayAlerted = overstayAlerted;
    }

    public void markExited(LocalDateTime exitTime) {
        this.exitTime = exitTime;
        this.active = false;
        this.parkingStatus = "CLOSED";
    }

    public void markExited(LocalDateTime exitTime, double parkingFee) {
        this.exitTime = exitTime;
        this.parkingFee = parkingFee;
        this.active = false;
        this.parkingStatus = "CLOSED";
    }

    public long getElapsedMinutes(LocalDateTime referenceTime) {
        LocalDateTime end = referenceTime != null ? referenceTime : LocalDateTime.now();
        if (entryTime == null || end.isBefore(entryTime)) {
            return 0L;
        }
        return ChronoUnit.MINUTES.between(entryTime, end);
    }

    public boolean isOverstay(LocalDateTime referenceTime) {
        return getElapsedMinutes(referenceTime) >= ParkingConstants.OVERSTAY_THRESHOLD_HOURS * 60L;
    }

    public String getDurationCategory(LocalDateTime referenceTime) {
        long minutes = getElapsedMinutes(referenceTime);
        if (minutes >= ParkingConstants.OVERSTAY_THRESHOLD_HOURS * 60L) {
            return "OVERSTAY";
        }
        if (minutes >= ParkingConstants.WARNING_THRESHOLD_HOURS * 60L) {
            return "WARNING";
        }
        return "NORMAL";
    }

    @Override
    public int compareTo(ParkingTicket other) {
        int timeCompare = this.entryTime.compareTo(other.entryTime);
        if (timeCompare != 0) {
            return timeCompare;
        }
        return this.ticketId.compareTo(other.ticketId);
    }

    @Override
    public String toString() {
        return String.format(
                "Ticket: %s | Vehicle: %s (%s) | Slot: %s | Entry: %s | Attendant: %s | Status: %s",
                ticketId,
                vehicle.getVehicleNumber(),
                vehicle.getVehicleType(),
                slot.getSlotId(),
                DateTimeHelper.format(entryTime),
                attendantName,
                parkingStatus != null ? parkingStatus : (active ? "ACTIVE" : "CLOSED"));
    }
}
