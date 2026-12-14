package test;

import database.ActivityLogDAO;
import database.DatabaseConnection;
import database.DatabaseInitializer;
import database.ParkingHistoryDAO;
import database.ParkingSlotDAO;
import database.ParkingTicketDAO;
import exception.DataStorageException;
import exception.InvalidVehicleException;
import java.io.File;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import manager.ParkingManager;
import model.ActivityLog;
import model.AvailabilitySnapshot;
import model.Bike;
import model.Car;
import model.DashboardStats;
import model.OverstayAlert;
import model.ParkingHistoryRecord;
import model.ParkingReceipt;
import model.ParkingSlot;
import model.ParkingTicket;
import model.Vehicle;
import service.FileStorageService;
import service.FileStorageService.BackupContent;
import service.FileStorageService.BackupResult;
import service.FileStorageService.HistoryTokenSummary;
import service.ParkingReportService;
import thread.AlertProcessorThread;
import thread.AlertQueue;
import thread.MonitorLog;
import thread.ParkingMonitor;
import util.CollectionUtils;
import util.GenericRepository;
import util.ParkingConstants;

/**
 * Comprehensive 20-case automated verification suite for SmartPark Pro (Evaluation 2).
 * Cleans up all synthetic test records and temporary files in finally blocks so
 * production data in smartpark_pro remains untouched.
 */
public class SmartParkVerificationSuite {

    private static final String PLATE_MAIN = "TN09SUITE1";
    private static final String PLATE_THREAD = "TN09SUITE2";

    private int passed = 0;
    private int failed = 0;

    private String mainTicketId;
    private String threadTicketId;
    private File tempBackupFile;
    private File tempSnapshotDir;
    private File tempRestoreDir;

    public static void main(String[] args) {
        SmartParkVerificationSuite suite = new SmartParkVerificationSuite();
        int exitCode = suite.runAll();
        System.exit(exitCode);
    }

    public int runAll() {
        System.out.println("==================================================================");
        System.out.println("  SMARTPARK PRO - EVALUATION 2 VERIFICATION SUITE (20 TEST CASES)");
        System.out.println("==================================================================");

        try {
            cleanupSyntheticData();

            ParkingManager mgr = new ParkingManager();
            ParkingReportService reportService = new ParkingReportService();
            FileStorageService fileStorage = new FileStorageService();

            runCase("TC01: Database Connection", () -> {
                if (!DatabaseConnection.testConnection()) {
                    throw new AssertionError("DatabaseConnection.testConnection() returned false");
                }
            });

            runCase("TC02: Database Initialization & 5x10 Slots", () -> {
                DatabaseInitializer.initializeDatabase();
                mgr.initializeData();
                try (Connection conn = DatabaseConnection.getConnection();
                     Statement st = conn.createStatement()) {
                    int tables = 0;
                    try (ResultSet rs = st.executeQuery("SHOW TABLES")) {
                        while (rs.next()) {
                            tables++;
                        }
                    }
                    if (tables != 6) {
                        throw new AssertionError("Expected 6 tables, found " + tables);
                    }
                    try (ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM parking_slots")) {
                        if (!rs.next() || rs.getInt(1) != 50) {
                            throw new AssertionError("Expected 50 parking slots");
                        }
                    }
                }
            });

            runCase("TC03: Vehicle Registration (CREATE)", () -> {
                Vehicle created = mgr.registerVehicleOnly(
                        new Car(PLATE_MAIN, "Suite Owner", "9800001111", "Sedan"));
                if (created.getVehicleId() <= 0) {
                    throw new AssertionError("Generated vehicle_id missing");
                }
            });

            runCase("TC04: Duplicate Vehicle Registration Prevention", () -> {
                try {
                    mgr.registerVehicleOnly(new Car(PLATE_MAIN, "Dup Owner", "9800002222", "SUV"));
                    throw new AssertionError("Expected InvalidVehicleException for duplicate vehicle");
                } catch (InvalidVehicleException expected) {
                    // Expected
                }
            });

            runCase("TC05: Vehicle Search (READ)", () -> {
                Vehicle found = mgr.findRegisteredVehicle(PLATE_MAIN);
                if (found == null || !"Suite Owner".equals(found.getOwnerName())) {
                    throw new AssertionError("Registered vehicle lookup failed");
                }
            });

            runCase("TC06: Vehicle Update (UPDATE)", () -> {
                Vehicle updated = mgr.updateVehicleDetails(PLATE_MAIN, "Suite Updated", "9800003333", "SUV");
                if (!"Suite Updated".equals(updated.getOwnerName())
                        || !updated.getSpecificDetail().contains("SUV")) {
                    throw new AssertionError("Vehicle update did not persist expected fields");
                }
            });

            runCase("TC07: Vehicle Deletion Restriction While Parked", () -> {
                Vehicle v = mgr.findRegisteredVehicle(PLATE_MAIN);
                ParkingTicket ticket = mgr.registerAndParkVehicle(v);
                mainTicketId = ticket.getTicketId();
                try {
                    mgr.deleteRegisteredVehicle(PLATE_MAIN);
                    throw new AssertionError("Parked vehicle deletion should have been blocked");
                } catch (InvalidVehicleException expected) {
                    // Expected business rule enforcement
                }
            });

            runCase("TC08: Parking Slot Allocation & DB Occupancy", () -> {
                ParkingTicket ticket = mgr.findActiveTicket(mainTicketId);
                ParkingSlot slot = new ParkingSlotDAO().findById(ticket.getSlot().getSlotId());
                if (slot == null || !slot.isOccupied()) {
                    throw new AssertionError("Assigned slot is not marked OCCUPIED in MySQL");
                }
            });

            runCase("TC09: Ticket Generation & Restart Persistence", () -> {
                ParkingManager restarted = new ParkingManager();
                restarted.initializeData();
                ParkingTicket reloaded = restarted.findActiveTicket(mainTicketId);
                if (reloaded == null || !PLATE_MAIN.equals(reloaded.getVehicle().getVehicleNumber())) {
                    throw new AssertionError("Ticket did not persist across ParkingManager restart");
                }
            });

            runCase("TC10: Vehicle Exit & Fee Calculation", () -> {
                ParkingReceipt receipt = mgr.exitVehicle(mainTicketId);
                if (receipt.getBilledHours() < 1 || receipt.getTotalFee() < ParkingConstants.CAR_HOURLY_RATE) {
                    throw new AssertionError("Invalid exit billing calculation");
                }
                ParkingTicket dbTicket = new ParkingTicketDAO().findByTicketId(mainTicketId);
                if (dbTicket == null || dbTicket.isActive() || !"CLOSED".equals(dbTicket.getParkingStatus())) {
                    throw new AssertionError("Ticket not marked CLOSED in MySQL after exit");
                }
            });

            runCase("TC11: Parking History Persistence & Safe Delete", () -> {
                boolean deletedClosed = mgr.deleteClosedTicket(mainTicketId);
                boolean historyExists = new ParkingHistoryDAO().findAll().stream()
                        .anyMatch(h -> mainTicketId.equals(h.getTicketId()));
                boolean vehicleDeleted = mgr.deleteRegisteredVehicle(PLATE_MAIN);
                boolean historyStillExists = new ParkingHistoryDAO().findAll().stream()
                        .anyMatch(h -> mainTicketId.equals(h.getTicketId()));
                if (!deletedClosed || !historyExists || !vehicleDeleted || !historyStillExists) {
                    throw new AssertionError("Completed parking_history was not preserved after safe deletion");
                }
            });

            runCase("TC12: Dashboard Calculations From Real DB", () -> {
                DashboardStats stats = mgr.getDashboardStats();
                AvailabilitySnapshot snapshot = mgr.getAvailabilitySnapshot();
                MonitorLog log = new MonitorLog();
                ParkingMonitor mon = new ParkingMonitor(mgr, log);
                String dashboard = reportService.buildDashboardReport(
                        snapshot, stats, mgr.getActiveTicketsCopy(), mon, log);
                if (stats.getTotalRegisteredVehicles() <= 0
                        || !dashboard.contains("ADVANCED DASHBOARD")
                        || !dashboard.contains("Today's Revenue")) {
                    throw new AssertionError("Dashboard metrics or formatting failed");
                }
            });

            runCase("TC13: 24-Hour Overstay Detection & No Auto-Release", () -> {
                ParkingTicket t = mgr.registerAndParkVehicle(
                        new Bike(PLATE_THREAD, "Thread Rider", "9800004444", true));
                threadTicketId = t.getTicketId();
                backdateTicketAsActive(threadTicketId, 26);
                mgr.reloadFromDatabase();

                ArrayList<OverstayAlert> alerts1 = mgr.detectAndRecordOverstays();
                ArrayList<OverstayAlert> alerts2 = mgr.detectAndRecordOverstays();
                ParkingTicket checked = mgr.findActiveTicket(threadTicketId);
                String durationReport = reportService.buildDurationReport(
                        mgr.getActiveTicketsCopy(), LocalDateTime.now());

                if (alerts1.size() != 1
                        || !alerts2.isEmpty()
                        || !"OVERSTAY".equals(checked.getParkingStatus())
                        || !checked.getSlot().isOccupied()
                        || !durationReport.contains("OVERSTAY")) {
                    throw new AssertionError("Overstay detection or duplicate alert guard failed");
                }
            });

            runCase("TC14: Persistent Activity Logging & File Export", () -> {
                ArrayList<ActivityLog> logs = new ActivityLogDAO().findAll();
                boolean hasOverstayAlert = logs.stream()
                        .anyMatch(l -> "OVERSTAY_ALERT".equals(l.getActivityType())
                                && PLATE_THREAD.equals(l.getVehicleNumber()));
                int exported = mgr.exportActivityLogsToFile();
                File logFile = new File(ParkingConstants.ACTIVITY_LOG_FILE);
                if (!hasOverstayAlert || exported <= 0 || !logFile.exists()) {
                    throw new AssertionError("Activity logging or file export failed");
                }
            });

            runCase("TC15: Producer-Consumer Coordination (wait/notifyAll)", () -> {
                // Reset synthetic ticket to unalerted active state so monitor->consumer processes it
                backdateTicketAsActive(threadTicketId, 28);
                mgr.reloadFromDatabase();

                MonitorLog mLog = new MonitorLog();
                AlertQueue queue = new AlertQueue(10);
                AlertProcessorThread consumer = new AlertProcessorThread(queue, mgr, mLog);
                ParkingMonitor producer = new ParkingMonitor(mgr, mLog, queue, 80L);

                consumer.startProcessor();
                Thread.sleep(80);
                producer.startMonitor();

                long deadline = System.currentTimeMillis() + 3000;
                while (mLog.getTotalAlertsProcessed() < 1 && System.currentTimeMillis() < deadline) {
                    Thread.sleep(50);
                }
                Thread.sleep(200); // Confirm no duplicate alert on subsequent cycles

                ParkingTicket dbTicket = new ParkingTicketDAO().findByTicketId(threadTicketId);
                producer.stopMonitor();
                consumer.stopProcessor();

                if (mLog.getTotalAlertsProcessed() != 1 || !dbTicket.isOverstayAlerted()) {
                    throw new AssertionError("Producer-consumer processed count="
                            + mLog.getTotalAlertsProcessed());
                }
            });

            runCase("TC16: Graceful Thread Shutdown", () -> {
                MonitorLog mLog = new MonitorLog();
                AlertQueue queue = new AlertQueue(5);
                AlertProcessorThread consumer = new AlertProcessorThread(queue, mgr, mLog);
                ParkingMonitor producer = new ParkingMonitor(mgr, mLog, queue, 100L);
                consumer.startProcessor();
                producer.startMonitor();
                Thread.sleep(100);
                producer.stopMonitor();
                consumer.stopProcessor();
                if (producer.isRunning() || consumer.isRunning()) {
                    throw new AssertionError("Background threads remained alive after stop");
                }
            });

            runCase("TC17: Stream API Reports", () -> {
                String sorted = reportService.buildVehiclesSortedByDurationReport(
                        mgr.getActiveTicketsCopy(), LocalDateTime.now());
                String typeFiltered = reportService.buildVehicleTypeReport(
                        mgr.getRegisteredVehiclesCopy(), mgr.getActiveTicketsCopy(), "CAR");
                String feeFiltered = reportService.buildHistoryFilteredByFeeReport(
                        mgr.getParkingHistoryCopy(), 40.0);
                String paged = reportService.buildLatestHistoryRecordsReport(
                        mgr.getParkingHistoryCopy(), 0, 2);
                List<String> distinctTypes = reportService.getDistinctRegisteredVehicleTypes(
                        mgr.getRegisteredVehiclesCopy());

                if (sorted.isEmpty() || !typeFiltered.contains("CAR")
                        || !feeFiltered.contains("TKT-") || paged.isEmpty()
                        || distinctTypes.size() < 3) {
                    throw new AssertionError("Stream API report output failed assertions");
                }
            });

            runCase("TC18: Lambda Expressions (Predicate/Consumer/Function/Comparator)", () -> {
                Predicate<Vehicle> isCar = v -> "CAR".equalsIgnoreCase(v.getVehicleType());
                List<Vehicle> cars = mgr.filterVehicles(isCar);
                AtomicInteger overstayHits = new AtomicInteger();
                Consumer<ParkingTicket> counter = t -> overstayHits.incrementAndGet();
                mgr.forEachMatchingTicket(t -> t.isOverstay(LocalDateTime.now()), counter);
                Function<Vehicle, String> toPlate = Vehicle::getVehicleNumber;
                List<String> plates = cars.stream().map(toPlate).toList();
                if (cars.isEmpty() || overstayHits.get() <= 0 || plates.size() != cars.size()) {
                    throw new AssertionError("Lambda expression operations failed");
                }
            });

            runCase("TC19: Byte Streams Backup/Restore & StreamTokenizer", () -> {
                BackupResult backup = fileStorage.createTimestampedBackup(
                        mgr.getUsersCopy(),
                        mgr.getRegisteredVehiclesCopy(),
                        mgr.getActiveTicketsCopy(),
                        mgr.getParkingHistoryCopy(),
                        mgr.getActivityLogsCopy());
                tempBackupFile = new File(backup.getBackupFilePath());
                tempSnapshotDir = new File(backup.getSnapshotDirectoryPath());

                BackupContent content = fileStorage.readBackupBundle(tempBackupFile);
                tempRestoreDir = new File(ParkingConstants.BACKUP_DIRECTORY, "suite_restore_tmp");
                deleteDirRecursive(tempRestoreDir);
                List<String> restored = fileStorage.restoreBackupFilesToDirectory(
                        tempBackupFile, tempRestoreDir, false);

                boolean overwriteBlocked = false;
                try {
                    fileStorage.restoreBackupFilesToDirectory(tempBackupFile, tempRestoreDir, false);
                } catch (DataStorageException expected) {
                    overwriteBlocked = true;
                }

                HistoryTokenSummary tokenSummary = fileStorage.analyzeHistoryWithStreamTokenizer(
                        ParkingConstants.HISTORY_FILE);

                if (content.getByteSize() <= 0 || restored.size() != 5 || !overwriteBlocked
                        || tokenSummary.getRecordCount() <= 0) {
                    throw new AssertionError("Byte-stream backup/restore or StreamTokenizer check failed");
                }
            });

            runCase("TC20: Generics & Application Restart Integrity", () -> {
                GenericRepository<Vehicle> repo = new GenericRepository<>(Vehicle::getVehicleNumber);
                mgr.getRegisteredVehiclesCopy().forEach(repo::addOrReplace);
                List<Car> cars = new ArrayList<>();
                for (Vehicle v : mgr.getRegisteredVehiclesCopy()) {
                    if (v instanceof Car c) {
                        cars.add(c);
                    }
                }
                double rateSum = CollectionUtils.sumVehicleHourlyRates(cars);
                List<Vehicle> copied = new ArrayList<>();
                int count = CollectionUtils.copyMatching(cars, copied, v -> v.getHourlyRate() >= 40.0);
                String joined = CollectionUtils.joinReports(
                        List.of(mgr.getAvailabilitySnapshot()), "GENERIC BOUNDED REPORT");

                if (repo.size() != mgr.getRegisteredVehiclesCopy().size()
                        || rateSum != cars.size() * 40.0
                        || count != cars.size()
                        || !joined.contains("Total Slots")) {
                    throw new AssertionError("Generics checks failed");
                }
            });

        } catch (Exception fatal) {
            System.out.println("[FATAL] Unexpected suite setup error: " + fatal.getMessage());
            failed++;
        } finally {
            try {
                cleanupSyntheticData();
                // Restore clean data/*.txt and activity_log.txt reflecting only real DB records
                ParkingManager cleanMgr = new ParkingManager();
                cleanMgr.initializeData();
                cleanMgr.saveAllRecords();
                cleanMgr.exportActivityLogsToFile();
            } catch (Exception cleanupEx) {
                System.out.println("[WARN] Cleanup warning: " + cleanupEx.getMessage());
            }
            if (tempBackupFile != null && tempBackupFile.exists()) {
                tempBackupFile.delete();
            }
            deleteDirRecursive(tempSnapshotDir);
            deleteDirRecursive(tempRestoreDir);
        }

        System.out.println("==================================================================");
        System.out.printf("  SUMMARY: %d PASSED, %d FAILED (TOTAL %d)%n", passed, failed, (passed + failed));
        System.out.println("==================================================================");
        return failed == 0 ? 0 : 1;
    }

    private void runCase(String name, TestAction action) {
        try {
            action.execute();
            passed++;
            System.out.println("  [PASS] " + name);
        } catch (Throwable t) {
            failed++;
            System.out.println("  [FAIL] " + name + " -> " + t.getMessage());
        }
    }

    private void backdateTicketAsActive(String ticketId, int hoursAgo) throws Exception {
        LocalDateTime backdated = LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS).minusHours(hoursAgo);
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "UPDATE parking_tickets SET entry_time = ?, parking_status = 'ACTIVE', "
                             + "overstay_alerted = FALSE WHERE ticket_id = ?")) {
            ps.setTimestamp(1, Timestamp.valueOf(backdated));
            ps.setString(2, ticketId);
            ps.executeUpdate();
        }
    }

    private void cleanupSyntheticData() throws Exception {
        try (Connection conn = DatabaseConnection.getConnection()) {
            cleanupPlate(conn, PLATE_MAIN, mainTicketId);
            cleanupPlate(conn, PLATE_THREAD, threadTicketId);
            new ParkingSlotDAO().syncSlotStatusesFromTickets();
        }
    }

    private void cleanupPlate(Connection conn, String plate, String ticketId) throws Exception {
        if (ticketId != null) {
            try (PreparedStatement ps = conn.prepareStatement("DELETE FROM parking_history WHERE ticket_id = ?")) {
                ps.setString(1, ticketId);
                ps.executeUpdate();
            }
            try (PreparedStatement ps = conn.prepareStatement("DELETE FROM activity_logs WHERE description LIKE ?")) {
                ps.setString(1, "%" + ticketId + "%");
                ps.executeUpdate();
            }
        }
        try (PreparedStatement ps = conn.prepareStatement("DELETE FROM activity_logs WHERE vehicle_number = ?")) {
            ps.setString(1, plate);
            ps.executeUpdate();
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "DELETE t FROM parking_tickets t INNER JOIN vehicles v ON t.vehicle_id = v.vehicle_id "
                        + "WHERE v.vehicle_number = ?")) {
            ps.setString(1, plate);
            ps.executeUpdate();
        }
        try (PreparedStatement ps = conn.prepareStatement("DELETE FROM vehicles WHERE vehicle_number = ?")) {
            ps.setString(1, plate);
            ps.executeUpdate();
        }
    }

    private void deleteDirRecursive(File dir) {
        if (dir == null || !dir.exists()) {
            return;
        }
        File[] children = dir.listFiles();
        if (children != null) {
            for (File child : children) {
                deleteDirRecursive(child);
            }
        }
        dir.delete();
    }

    @FunctionalInterface
    private interface TestAction {
        void execute() throws Exception;
    }
}
