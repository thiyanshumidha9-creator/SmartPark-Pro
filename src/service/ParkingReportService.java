package service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import manager.ParkingLayout;
import model.ActivityLog;
import model.AvailabilitySnapshot;
import model.DashboardStats;
import model.OverstayAlert;
import model.ParkingHistoryRecord;
import model.ParkingSlot;
import model.ParkingTicket;
import model.User;
import model.Vehicle;
import thread.AlertProcessorThread;
import thread.MonitorLog;
import thread.ParkingMonitor;
import util.ConsoleFormatter;
import util.DateTimeHelper;
import util.ParkingConstants;

/**
 * Formats parking grids, active ticket lists, sorted history, and dashboard reports.
 */
public class ParkingReportService {

    public String buildAvailabilityReport(ParkingLayout layout, AvailabilitySnapshot snapshot) {
        StringBuilder sb = new StringBuilder();
        sb.append(ConsoleFormatter.header("PARKING AVAILABILITY & 5x10 SLOT GRID")).append('\n');
        sb.append(snapshot.generateReport());
        sb.append(ConsoleFormatter.divider('-')).append('\n');
        sb.append("  Legend: [ID TYPE: STATUS]  (B=Bike, C=Car, T=Truck, G=General)\n");

        for (int f = 0; f < layout.getFloorCount(); f++) {
            sb.append("\n  Floor ").append(f + 1).append(":\n");
            for (int s = 0; s < layout.getSlotsPerFloor(); s++) {
                ParkingSlot slot = layout.getSlot(f, s);
                String statusText = slot.isOccupied()
                        ? ("OCC:" + slot.getCurrentVehicleNumber())
                        : "FREE";
                String cell = String.format("[%s %-7s: %-14s]",
                        slot.getSlotId(),
                        slot.getSlotType(),
                        statusText);
                sb.append("  ").append(cell);
                if ((s + 1) % 2 == 0) {
                    sb.append('\n');
                }
            }
        }
        sb.append(ConsoleFormatter.divider('='));
        return sb.toString();
    }

    public String buildActiveTicketsReport(ArrayList<ParkingTicket> activeTickets) {
        StringBuilder sb = new StringBuilder();
        sb.append(ConsoleFormatter.header("ACTIVE PARKING TICKETS (" + activeTickets.size() + ")")).append('\n');
        if (activeTickets.isEmpty()) {
            sb.append("  No vehicles are currently parked.\n");
            sb.append(ConsoleFormatter.divider('='));
            return sb.toString();
        }

        Collections.sort(activeTickets);
        Iterator<ParkingTicket> iterator = activeTickets.iterator();
        while (iterator.hasNext()) {
            ParkingTicket ticket = iterator.next();
            sb.append("  ").append(ticket.toString()).append('\n');
        }
        sb.append(ConsoleFormatter.divider('='));
        return sb.toString();
    }

    public String buildHistoryReport(ArrayList<ParkingHistoryRecord> history, boolean sortByHighestFee) {
        StringBuilder sb = new StringBuilder();
        String mode = sortByHighestFee ? "Sorted by Highest Fee" : "Sorted by Most Recent Exit";
        sb.append(ConsoleFormatter.header("PARKING HISTORY (" + history.size() + ") - " + mode)).append('\n');
        if (history.isEmpty()) {
            sb.append("  No completed parking history records yet.\n");
            sb.append(ConsoleFormatter.divider('='));
            return sb.toString();
        }

        List<ParkingHistoryRecord> sortedHistory = sortByHighestFee
                ? history.stream()
                        .sorted(Comparator.comparingDouble(ParkingHistoryRecord::getFeePaid)
                                .reversed()
                                .thenComparing(ParkingHistoryRecord::getExitTime, Comparator.reverseOrder()))
                        .toList()
                : history.stream()
                        .sorted(Comparator.comparing(ParkingHistoryRecord::getExitTime).reversed()
                                .thenComparing(ParkingHistoryRecord::getTicketId, Comparator.reverseOrder()))
                        .toList();

        double totalRevenue = sortedHistory.stream()
                .mapToDouble(ParkingHistoryRecord::getFeePaid)
                .sum();
        for (ParkingHistoryRecord record : sortedHistory) {
            sb.append("  ").append(record.toString()).append('\n');
        }
        sb.append(ConsoleFormatter.divider('-')).append('\n');
        sb.append("  Total Historical Revenue: ").append(ConsoleFormatter.formatCurrency(totalRevenue)).append('\n');
        sb.append(ConsoleFormatter.divider('='));
        return sb.toString();
    }

    public String buildDashboardReport(
            AvailabilitySnapshot snapshot,
            ArrayList<ParkingTicket> activeTickets,
            ArrayList<ParkingHistoryRecord> history,
            ArrayList<Vehicle> registeredVehicles,
            ArrayList<User> users,
            ParkingMonitor monitor,
            MonitorLog monitorLog) {
        int overstayCount = 0;
        LocalDateTime now = LocalDateTime.now();
        for (ParkingTicket ticket : activeTickets) {
            if (ticket.isOverstay(now)
                    || ParkingConstants.TICKET_STATUS_OVERSTAY.equalsIgnoreCase(ticket.getParkingStatus())) {
                overstayCount++;
            }
        }
        double totalRevenue = 0.0;
        for (ParkingHistoryRecord record : history) {
            totalRevenue += record.getFeePaid();
        }
        DashboardStats fallbackStats = new DashboardStats(
                registeredVehicles.size(),
                activeTickets.size(),
                users.size(),
                overstayCount,
                0,
                0,
                0.0,
                history.size(),
                totalRevenue);
        return buildDashboardReport(snapshot, fallbackStats, activeTickets, monitor, monitorLog);
    }

    public String buildDashboardReport(
            AvailabilitySnapshot snapshot,
            DashboardStats stats,
            ArrayList<ParkingTicket> activeTickets,
            ParkingMonitor monitor,
            MonitorLog monitorLog) {
        return buildDashboardReport(snapshot, stats, activeTickets, monitor, null, monitorLog);
    }

    public String buildDashboardReport(
            AvailabilitySnapshot snapshot,
            DashboardStats stats,
            ArrayList<ParkingTicket> activeTickets,
            ParkingMonitor monitor,
            AlertProcessorThread alertProcessor,
            MonitorLog monitorLog) {
        StringBuilder sb = new StringBuilder();
        sb.append(ConsoleFormatter.header(ParkingConstants.MALL_NAME + " - ADVANCED DASHBOARD")).append('\n');

        double occupancyPercent = snapshot.getTotalSlots() == 0
                ? 0.0
                : (snapshot.getOccupiedSlots() * 100.0) / snapshot.getTotalSlots();

        int parkedBikes = 0;
        int parkedCars = 0;
        int parkedTrucks = 0;
        for (int i = 0; i < activeTickets.size(); i++) {
            String type = activeTickets.get(i).getVehicle().getVehicleType();
            if (ParkingConstants.VEHICLE_TYPE_BIKE.equals(type)) {
                parkedBikes++;
            } else if (ParkingConstants.VEHICLE_TYPE_CAR.equals(type)) {
                parkedCars++;
            } else if (ParkingConstants.VEHICLE_TYPE_TRUCK.equals(type)) {
                parkedTrucks++;
            }
        }

        sb.append("  Registered Vehicles : ").append(stats.getTotalRegisteredVehicles())
                .append("  (Users: ").append(stats.getTotalUsers()).append(")\n");
        sb.append("  Currently Parked    : ").append(stats.getCurrentlyParkedVehicles())
                .append("  [Bikes=").append(parkedBikes)
                .append(", Cars=").append(parkedCars)
                .append(", Trucks=").append(parkedTrucks).append("]\n");
        sb.append(String.format("  Slot Utilization    : Occupied=%d, Available=%d / %d (%.1f%%)%n",
                snapshot.getOccupiedSlots(),
                snapshot.getFreeSlots(),
                snapshot.getTotalSlots(),
                occupancyPercent));
        sb.append("  Overstay Vehicles   : ").append(stats.getOverstayCount())
                .append("  (>= ").append(ParkingConstants.OVERSTAY_THRESHOLD_HOURS).append(" hours)\n");
        sb.append("  Today's Entries     : ").append(stats.getTodayEntries())
                .append(" | Today's Exits: ").append(stats.getTodayExits()).append('\n');
        sb.append("  Today's Revenue     : ").append(ConsoleFormatter.formatCurrency(stats.getTodayRevenue())).append('\n');
        sb.append("  Completed Trips     : ").append(stats.getTotalCompletedTrips())
                .append(" | Total Revenue: ")
                .append(ConsoleFormatter.formatCurrency(stats.getTotalHistoricalRevenue())).append('\n');

        sb.append(ConsoleFormatter.subHeader("BACKGROUND MONITOR & ALERT PIPELINE STATUS")).append('\n');
        sb.append("  Producer (Monitor)  : ").append(monitor.isRunning() ? "YES" : "NO")
                .append(" (Thread State: ").append(monitor.getThreadStateName()).append(")\n");
        if (alertProcessor != null) {
            sb.append("  Consumer (Alerts)   : ").append(alertProcessor.isRunning() ? "YES" : "NO")
                    .append(" (Thread State: ").append(alertProcessor.getThreadStateName()).append(")\n");
        }
        sb.append("  Checks Completed    : ").append(monitorLog.getTotalChecks())
                .append(" | Alerts Processed: ").append(monitorLog.getTotalAlertsProcessed()).append('\n');

        AvailabilitySnapshot lastMonitored = monitorLog.getLatestSnapshot();
        if (lastMonitored != null) {
            sb.append("  Last Monitored At   : ").append(DateTimeHelper.format(lastMonitored.getCapturedAt())).append('\n');
        }

        ArrayList<String> recentEntries = monitorLog.getRecentEntries();
        sb.append("  Recent Snapshots    :\n");
        if (recentEntries.isEmpty()) {
            sb.append("    (Waiting for first monitor snapshot...)\n");
        } else {
            int start = Math.max(0, recentEntries.size() - 5);
            for (int i = start; i < recentEntries.size(); i++) {
                sb.append("    ").append(recentEntries.get(i)).append('\n');
            }
        }
        sb.append(ConsoleFormatter.divider('='));
        return sb.toString();
    }

    public String buildDurationReport(ArrayList<ParkingTicket> activeTickets, LocalDateTime referenceTime) {
        LocalDateTime now = referenceTime != null ? referenceTime : LocalDateTime.now();
        StringBuilder sb = new StringBuilder();
        sb.append(ConsoleFormatter.header("PARKING DURATION REPORT (" + activeTickets.size() + " ACTIVE)")).append('\n');

        if (activeTickets.isEmpty()) {
            sb.append("  No vehicles are currently parked.\n");
            sb.append(ConsoleFormatter.divider('='));
            return sb.toString();
        }

        int normalCount = 0;
        int warningCount = 0;
        int overstayCount = 0;
        ParkingTicket longestTicket = null;
        long longestMinutes = -1L;

        sb.append(String.format("  %-12s | %-16s | %-7s | %-19s | %-12s | %-8s%n",
                "Vehicle", "Owner", "Slot", "Entry Time", "Duration", "Status"));
        sb.append("  ").append(ConsoleFormatter.divider('-')).append('\n');

        for (ParkingTicket ticket : activeTickets) {
            long minutes = ticket.getElapsedMinutes(now);
            String category = ticket.getDurationCategory(now);
            if ("OVERSTAY".equals(category)) {
                overstayCount++;
            } else if ("WARNING".equals(category)) {
                warningCount++;
            } else {
                normalCount++;
            }

            if (minutes > longestMinutes) {
                longestMinutes = minutes;
                longestTicket = ticket;
            }

            sb.append(String.format("  %-12s | %-16s | %-7s | %-19s | %-12s | %-8s%n",
                    ticket.getVehicle().getVehicleNumber(),
                    truncate(ticket.getVehicle().getOwnerName(), 16),
                    ticket.getSlot().getSlotId(),
                    DateTimeHelper.format(ticket.getEntryTime()),
                    OverstayAlert.formatMinutes(minutes),
                    category));
        }

        sb.append("  ").append(ConsoleFormatter.divider('-')).append('\n');
        sb.append("  Categories: NORMAL (<12h)=").append(normalCount)
                .append(" | WARNING (12h-<24h)=").append(warningCount)
                .append(" | OVERSTAY (>=24h)=").append(overstayCount).append('\n');

        if (longestTicket != null) {
            sb.append("  Longest Currently Parked: ")
                    .append(longestTicket.getVehicle().getVehicleNumber())
                    .append(" (Owner: ").append(longestTicket.getVehicle().getOwnerName())
                    .append(", Slot: ").append(longestTicket.getSlot().getSlotId())
                    .append(", Entry: ").append(DateTimeHelper.format(longestTicket.getEntryTime()))
                    .append(", Duration: ").append(OverstayAlert.formatMinutes(longestMinutes))
                    .append(", Status: ").append(longestTicket.getDurationCategory(now))
                    .append(")\n");
        }
        sb.append(ConsoleFormatter.divider('='));
        return sb.toString();
    }

    public String buildOverstayReport(
            ArrayList<ParkingTicket> activeTickets,
            ArrayList<OverstayAlert> alerts,
            LocalDateTime referenceTime) {
        LocalDateTime now = referenceTime != null ? referenceTime : LocalDateTime.now();
        StringBuilder sb = new StringBuilder();
        sb.append(ConsoleFormatter.header("24-HOUR OVERSTAY REPORT & ALERTS")).append('\n');

        Predicate<ParkingTicket> isOverstayPredicate = ticket -> ticket.isOverstay(now)
                || ParkingConstants.TICKET_STATUS_OVERSTAY.equalsIgnoreCase(ticket.getParkingStatus());

        List<ParkingTicket> overstayTickets = activeTickets.stream()
                .filter(isOverstayPredicate)
                .sorted(Comparator.comparingLong((ParkingTicket t) -> t.getElapsedMinutes(now)).reversed())
                .toList();

        if (overstayTickets.isEmpty()) {
            sb.append("  No overstay vehicles (>= 24 hours) currently parked.\n");
        } else {
            sb.append("  Total Overstay Vehicles: ").append(overstayTickets.size())
                    .append(" (Manual exit required; slots are NOT auto-released)\n\n");
            Consumer<ParkingTicket> appendOverstayLine = t -> sb.append("  - Vehicle : ")
                    .append(t.getVehicle().getVehicleNumber())
                    .append(" | Owner: ").append(t.getVehicle().getOwnerName())
                    .append(" | Slot: ").append(t.getSlot().getSlotId())
                    .append(" | Entry: ").append(DateTimeHelper.format(t.getEntryTime()))
                    .append(" | Duration: ").append(OverstayAlert.formatMinutes(t.getElapsedMinutes(now)))
                    .append(" | Status: ").append(t.getParkingStatus())
                    .append('\n');
            overstayTickets.forEach(appendOverstayLine);
        }

        if (alerts != null && !alerts.isEmpty()) {
            sb.append(ConsoleFormatter.subHeader("OVERSTAY ALERTS (" + alerts.size() + ")")).append('\n');
            alerts.forEach(alert -> sb.append("  ").append(alert).append('\n'));
        }
        sb.append(ConsoleFormatter.divider('='));
        return sb.toString();
    }

    /**
     * Stream API + Lambda Report 1: Active vehicles sorted by longest parking duration first.
     */
    public String buildVehiclesSortedByDurationReport(
            List<ParkingTicket> activeTickets,
            LocalDateTime referenceTime) {
        LocalDateTime now = referenceTime != null ? referenceTime : LocalDateTime.now();
        StringBuilder sb = new StringBuilder();
        sb.append(ConsoleFormatter.header("ACTIVE VEHICLES SORTED BY DURATION (STREAM API)")).append('\n');

        Comparator<ParkingTicket> byDurationDesc =
                Comparator.comparingLong((ParkingTicket t) -> t.getElapsedMinutes(now)).reversed();

        Function<ParkingTicket, String> rowMapper = t -> String.format(
                "  %-9s | %-12s | %-5s | %-7s | %-12s | %-8s",
                t.getTicketId(),
                t.getVehicle().getVehicleNumber(),
                t.getVehicle().getVehicleType(),
                t.getSlot().getSlotId(),
                OverstayAlert.formatMinutes(t.getElapsedMinutes(now)),
                t.getDurationCategory(now));

        List<String> rows = activeTickets.stream()
                .sorted(byDurationDesc)
                .map(rowMapper)
                .collect(Collectors.toList());

        if (rows.isEmpty()) {
            sb.append("  No active parked vehicles.\n");
        } else {
            rows.forEach(line -> sb.append(line).append('\n'));
        }
        sb.append(ConsoleFormatter.divider('='));
        return sb.toString();
    }

    /**
     * Stream API + Lambda Report 2: Select active vehicles exceeding a minimum duration threshold.
     */
    public String buildDurationThresholdReport(
            List<ParkingTicket> activeTickets,
            long minMinutes,
            LocalDateTime referenceTime) {
        LocalDateTime now = referenceTime != null ? referenceTime : LocalDateTime.now();
        StringBuilder sb = new StringBuilder();
        sb.append(ConsoleFormatter.header(
                "VEHICLES PARKED >= " + OverstayAlert.formatMinutes(minMinutes) + " (LAMBDA FILTER)")).append('\n');

        Predicate<ParkingTicket> durationFilter = t -> t.getElapsedMinutes(now) >= minMinutes;
        List<ParkingTicket> matching = activeTickets.stream()
                .filter(durationFilter)
                .sorted(Comparator.comparingLong((ParkingTicket t) -> t.getElapsedMinutes(now)).reversed())
                .toList();

        if (matching.isEmpty()) {
            sb.append("  No parked vehicles match that minimum duration.\n");
        } else {
            matching.forEach(t -> sb.append("  ")
                    .append(t.getVehicle().getVehicleNumber())
                    .append(" (").append(t.getSlot().getSlotId()).append(") - ")
                    .append(OverstayAlert.formatMinutes(t.getElapsedMinutes(now)))
                    .append(" [").append(t.getDurationCategory(now)).append("]\n"));
        }
        sb.append(ConsoleFormatter.divider('='));
        return sb.toString();
    }

    /**
     * Stream API + Lambda Report 3: Filter registered & active vehicles by vehicle type.
     */
    public String buildVehicleTypeReport(
            List<Vehicle> registeredVehicles,
            List<ParkingTicket> activeTickets,
            String vehicleType) {
        String targetType = vehicleType == null ? "" : vehicleType.trim().toUpperCase();
        StringBuilder sb = new StringBuilder();
        sb.append(ConsoleFormatter.header("VEHICLE TYPE FILTER REPORT: " + targetType)).append('\n');

        Predicate<Vehicle> vehicleTypePredicate = v -> targetType.equalsIgnoreCase(v.getVehicleType());
        List<Vehicle> matchingRegistered = registeredVehicles.stream()
                .filter(vehicleTypePredicate)
                .sorted(Comparator.comparing(Vehicle::getVehicleNumber))
                .toList();

        List<ParkingTicket> matchingActive = activeTickets.stream()
                .filter(t -> targetType.equalsIgnoreCase(t.getVehicle().getVehicleType()))
                .sorted(Comparator.comparing(ParkingTicket::getEntryTime))
                .toList();

        sb.append("  Registered ").append(targetType).append("s (").append(matchingRegistered.size()).append("):\n");
        if (matchingRegistered.isEmpty()) {
            sb.append("    None registered.\n");
        } else {
            Consumer<Vehicle> appendVehicle = v -> sb.append("    ").append(v).append('\n');
            matchingRegistered.forEach(appendVehicle);
        }

        sb.append("\n  Currently Parked ").append(targetType).append("s (").append(matchingActive.size()).append("):\n");
        if (matchingActive.isEmpty()) {
            sb.append("    None currently parked.\n");
        } else {
            matchingActive.forEach(t -> sb.append("    ").append(t).append('\n'));
        }
        sb.append(ConsoleFormatter.divider('='));
        return sb.toString();
    }

    /**
     * Stream API + Lambda Report 4: Filter parking history by minimum fee and sort by fee descending.
     */
    public String buildHistoryFilteredByFeeReport(List<ParkingHistoryRecord> history, double minFee) {
        StringBuilder sb = new StringBuilder();
        sb.append(ConsoleFormatter.header(
                String.format("PARKING HISTORY WITH FEE >= %s (STREAM API)", ConsoleFormatter.formatCurrency(minFee))))
                .append('\n');

        Predicate<ParkingHistoryRecord> feeFilter = record -> record.getFeePaid() >= minFee;
        List<ParkingHistoryRecord> filtered = history.stream()
                .filter(feeFilter)
                .sorted(Comparator.comparingDouble(ParkingHistoryRecord::getFeePaid)
                        .reversed()
                        .thenComparing(ParkingHistoryRecord::getExitTime, Comparator.reverseOrder()))
                .collect(Collectors.toList());

        if (filtered.isEmpty()) {
            sb.append("  No history records match the minimum fee filter.\n");
        } else {
            filtered.forEach(r -> sb.append("  ").append(r).append('\n'));
            double sum = filtered.stream().mapToDouble(ParkingHistoryRecord::getFeePaid).sum();
            sb.append(ConsoleFormatter.divider('-')).append('\n');
            sb.append("  Matching Records: ").append(filtered.size())
                    .append(" | Combined Fee: ").append(ConsoleFormatter.formatCurrency(sum)).append('\n');
        }
        sb.append(ConsoleFormatter.divider('='));
        return sb.toString();
    }

    /**
     * Stream API Report 5: Latest parking history records using skip() and limit().
     */
    public String buildLatestHistoryRecordsReport(
            List<ParkingHistoryRecord> history,
            int skipCount,
            int limitCount) {
        int safeSkip = Math.max(0, skipCount);
        int safeLimit = Math.max(1, limitCount);
        StringBuilder sb = new StringBuilder();
        sb.append(ConsoleFormatter.header(
                "LATEST PARKING RECORDS (skip=" + safeSkip + ", limit=" + safeLimit + ")")).append('\n');

        List<ParkingHistoryRecord> page = history.stream()
                .sorted(Comparator.comparing(ParkingHistoryRecord::getExitTime).reversed()
                        .thenComparing(ParkingHistoryRecord::getTicketId, Comparator.reverseOrder()))
                .skip(safeSkip)
                .limit(safeLimit)
                .toList();

        if (page.isEmpty()) {
            sb.append("  No parking history records in this range.\n");
        } else {
            page.forEach(r -> sb.append("  ").append(r).append('\n'));
        }
        sb.append(ConsoleFormatter.divider('='));
        return sb.toString();
    }

    /**
     * Stream API Report 6: Distinct registered vehicle types using map() + distinct() + collect().
     */
    public List<String> getDistinctRegisteredVehicleTypes(List<Vehicle> registeredVehicles) {
        return registeredVehicles.stream()
                .map(Vehicle::getVehicleType)
                .distinct()
                .sorted()
                .collect(Collectors.toList());
    }

    public String buildDistinctVehicleTypesReport(List<Vehicle> registeredVehicles) {
        StringBuilder sb = new StringBuilder();
        sb.append(ConsoleFormatter.header("DISTINCT REGISTERED VEHICLE TYPES (STREAM API)")).append('\n');

        List<String> distinctTypes = getDistinctRegisteredVehicleTypes(registeredVehicles);
        if (distinctTypes.isEmpty()) {
            sb.append("  No registered vehicles found.\n");
        } else {
            sb.append("  Distinct Types (").append(distinctTypes.size()).append("): ")
                    .append(String.join(", ", distinctTypes)).append('\n');
            distinctTypes.forEach(type -> {
                long count = registeredVehicles.stream()
                        .filter(v -> type.equals(v.getVehicleType()))
                        .count();
                sb.append("    - ").append(type).append(": ").append(count).append(" vehicle(s)\n");
            });
        }
        sb.append(ConsoleFormatter.divider('='));
        return sb.toString();
    }

    public String buildActivityLogsReport(ArrayList<ActivityLog> logs) {
        StringBuilder sb = new StringBuilder();
        sb.append(ConsoleFormatter.header("PERSISTENT ACTIVITY LOGS (" + logs.size() + ")")).append('\n');
        if (logs.isEmpty()) {
            sb.append("  No activity logs recorded yet.\n");
            sb.append(ConsoleFormatter.divider('='));
            return sb.toString();
        }
        for (ActivityLog log : logs) {
            sb.append("  ").append(log.toExportLine()).append('\n');
        }
        sb.append(ConsoleFormatter.divider('='));
        return sb.toString();
    }

    private String truncate(String text, int maxLen) {
        if (text == null) {
            return "";
        }
        if (text.length() <= maxLen) {
            return text;
        }
        return text.substring(0, maxLen - 2) + "..";
    }
}
