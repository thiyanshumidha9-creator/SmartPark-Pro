package main;

import exception.DataStorageException;
import exception.InvalidTimeException;
import exception.InvalidVehicleException;
import exception.NoAvailableSlotException;
import exception.TicketNotFoundException;
import java.io.File;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Scanner;
import manager.ParkingManager;
import model.ActivityLog;
import model.AvailabilitySnapshot;
import model.Bike;
import model.Car;
import model.Customer;
import model.DashboardStats;
import model.OverstayAlert;
import model.ParkingReceipt;
import model.ParkingTicket;
import model.Truck;
import model.Vehicle;
import service.FileStorageService.BackupResult;
import service.FileStorageService.HistoryTokenSummary;
import service.ParkingReportService;
import thread.AlertProcessorThread;
import thread.MonitorLog;
import thread.ParkingMonitor;
import util.CollectionUtils;
import util.ConsoleFormatter;
import util.InputValidator;
import util.ParkingConstants;
import util.TicketIdGenerator;

/**
 * Handles interactive console menus, input collection, and user feedback.
 */
public class ConsoleUI {

    private final ParkingManager parkingManager;
    private final ParkingReportService reportService;
    private final ParkingMonitor monitor;
    private final AlertProcessorThread alertProcessor;
    private final MonitorLog monitorLog;
    private final Scanner scanner;

    public ConsoleUI(
            ParkingManager parkingManager,
            ParkingReportService reportService,
            ParkingMonitor monitor,
            MonitorLog monitorLog,
            Scanner scanner) {
        this(parkingManager, reportService, monitor, null, monitorLog, scanner);
    }

    public ConsoleUI(
            ParkingManager parkingManager,
            ParkingReportService reportService,
            ParkingMonitor monitor,
            AlertProcessorThread alertProcessor,
            MonitorLog monitorLog,
            Scanner scanner) {
        this.parkingManager = parkingManager;
        this.reportService = reportService;
        this.monitor = monitor;
        this.alertProcessor = alertProcessor;
        this.monitorLog = monitorLog;
        this.scanner = scanner;
    }

    public void runMenuLoop() {
        boolean exitRequested = false;
        while (!exitRequested) {
            printMainMenu();
            int choice = InputValidator.readIntInRange(scanner, "Enter your choice (1-11): ", 1, 11);
            switch (choice) {
                case 1:
                    handleRegisterAndPark();
                    break;
                case 2:
                    handleViewAvailability();
                    break;
                case 3:
                    handleFindActiveTicket();
                    break;
                case 4:
                    handleProcessExit();
                    break;
                case 5:
                    handleViewHistory();
                    break;
                case 6:
                    handleViewDashboard();
                    break;
                case 7:
                    handleSaveRecords();
                    break;
                case 8:
                    handleManageVehiclesAndTickets();
                    break;
                case 9:
                    handleDurationAndOverstayReports();
                    break;
                case 10:
                    handleActivityLogsMenu();
                    break;
                case 11:
                    exitRequested = handleExitApplication();
                    break;
                default:
                    System.out.println("Invalid selection.");
                    break;
            }
        }
    }

    private void printMainMenu() {
        System.out.println(ConsoleFormatter.header(ParkingConstants.APP_NAME + " - " + ParkingConstants.MALL_NAME));
        System.out.println("  Attendant: " + parkingManager.getActiveAttendant().getName()
                + " | Gate: " + parkingManager.getActiveAttendant().getGateNumber());
        AvailabilitySnapshot latest = monitorLog.getLatestSnapshot();
        if (latest != null) {
            System.out.println("  Monitor  : " + latest.toCompactLine());
        }
        System.out.println(ConsoleFormatter.divider('-'));
        System.out.println("  1. Register and park vehicle");
        System.out.println("  2. View parking availability (5x10 Grid)");
        System.out.println("  3. Find active ticket");
        System.out.println("  4. Process vehicle exit");
        System.out.println("  5. View parking history");
        System.out.println("  6. View dashboard & monitor status");
        System.out.println("  7. Backup, restore & file tools");
        System.out.println("  8. Manage vehicles & tickets (CRUD)");
        System.out.println("  9. Reports & analytics (Duration / Overstay / Streams)");
        System.out.println(" 10. Activity logs & export");
        System.out.println(" 11. Exit");
        System.out.println(ConsoleFormatter.divider('-'));
    }

    private void handleRegisterAndPark() {
        System.out.println(ConsoleFormatter.subHeader("REGISTER & PARK VEHICLE"));
        String vehicleNumber = InputValidator.readVehicleNumber(scanner, "Vehicle Number (e.g. MH12AB1234): ");

        Vehicle vehicle = parkingManager.findRegisteredVehicle(vehicleNumber);
        if (vehicle != null) {
            System.out.println("Found existing registered vehicle: " + vehicle);
            boolean useExisting = InputValidator.readYesNo(scanner, "Use saved vehicle details?");
            if (!useExisting) {
                vehicle = promptForNewVehicle(vehicleNumber);
            }
        } else {
            vehicle = promptForNewVehicle(vehicleNumber);
        }

        try {
            ParkingTicket ticket = parkingManager.registerAndParkVehicle(vehicle);
            System.out.println("\nVehicle parked successfully!");
            System.out.println("  Ticket ID   : " + ticket.getTicketId());
            System.out.println("  Assigned    : " + ticket.getSlot().getSlotId()
                    + " (" + ticket.getSlot().getSlotType() + " slot, Floor "
                    + ticket.getSlot().getFloorNumber() + ")");
            System.out.println("  Rate        : " + ConsoleFormatter.formatCurrency(vehicle.getHourlyRate()) + "/hr");
        } catch (InvalidVehicleException | NoAvailableSlotException | DataStorageException e) {
            System.out.println("\nCannot park vehicle: " + e.getMessage());
        }
    }

    private Vehicle promptForNewVehicle(String vehicleNumber) {
        System.out.println("Select Vehicle Type:");
        System.out.println("  1. Bike  (" + ConsoleFormatter.formatCurrency(ParkingConstants.BIKE_HOURLY_RATE) + "/hr)");
        System.out.println("  2. Car   (" + ConsoleFormatter.formatCurrency(ParkingConstants.CAR_HOURLY_RATE) + "/hr)");
        System.out.println("  3. Truck (" + ConsoleFormatter.formatCurrency(ParkingConstants.TRUCK_HOURLY_RATE) + "/hr)");
        int typeChoice = InputValidator.readIntInRange(scanner, "Type (1-3): ", 1, 3);

        String ownerName = InputValidator.readNonEmptyString(scanner, "Owner Name: ");
        String ownerPhone = InputValidator.readPhoneNumber(scanner, "Owner Phone: ");

        parkingManager.addUser(new Customer(TicketIdGenerator.nextUserId(), ownerName, ownerPhone, "Regular"));

        if (typeChoice == 1) {
            boolean helmetStorage = InputValidator.readYesNo(scanner, "Has helmet storage?");
            return new Bike(vehicleNumber, ownerName, ownerPhone, helmetStorage);
        }
        if (typeChoice == 2) {
            String bodyType = InputValidator.readNonEmptyString(scanner, "Car Body Type (e.g. Sedan/SUV/Hatchback): ");
            return new Car(vehicleNumber, ownerName, ownerPhone, bodyType);
        }
        double capacity = InputValidator.readPositiveDouble(scanner, "Truck Load Capacity (tons): ", 50.0);
        return new Truck(vehicleNumber, ownerName, ownerPhone, capacity);
    }

    private void handleViewAvailability() {
        AvailabilitySnapshot snapshot = parkingManager.getAvailabilitySnapshot();
        String report = reportService.buildAvailabilityReport(parkingManager.getLayout(), snapshot);
        System.out.println(report);
    }

    private void handleFindActiveTicket() {
        System.out.println(ConsoleFormatter.subHeader("FIND ACTIVE TICKET"));
        System.out.println("  1. Search by Ticket ID or Vehicle Number");
        System.out.println("  2. View all active tickets");
        int option = InputValidator.readIntInRange(scanner, "Choose (1-2): ", 1, 2);

        if (option == 2) {
            ArrayList<ParkingTicket> active = parkingManager.getActiveTicketsCopy();
            System.out.println(reportService.buildActiveTicketsReport(active));
            return;
        }

        String query = InputValidator.readNonEmptyString(scanner, "Enter Ticket ID (e.g. TKT-1001) or Vehicle Number: ");
        try {
            ParkingTicket ticket = parkingManager.findActiveTicket(query);
            System.out.println("\nActive Ticket Found:");
            System.out.println("  " + ticket);
            System.out.println("  Owner Details : " + ticket.getVehicle().getOwnerName()
                    + " (" + ticket.getVehicle().getOwnerPhone() + ")");
            System.out.println("  Vehicle Info  : " + ticket.getVehicle().getSpecificDetail());
        } catch (TicketNotFoundException e) {
            System.out.println("\n" + e.getMessage());
        }
    }

    private void handleProcessExit() {
        System.out.println(ConsoleFormatter.subHeader("PROCESS VEHICLE EXIT"));
        String query = InputValidator.readNonEmptyString(scanner, "Enter Ticket ID or Vehicle Number to exit: ");
        try {
            ParkingReceipt receipt = parkingManager.exitVehicle(query);
            System.out.println(receipt.generateReport());
            System.out.println("Slot " + receipt.getSlotId() + " is now available.");
        } catch (TicketNotFoundException | InvalidTimeException | DataStorageException e) {
            System.out.println("\nExit failed: " + e.getMessage());
        }
    }

    private void handleViewHistory() {
        System.out.println(ConsoleFormatter.subHeader("VIEW PARKING HISTORY"));
        System.out.println("  1. Most recent exit first");
        System.out.println("  2. Highest fee paid first");
        int sortOption = InputValidator.readIntInRange(scanner, "Sort order (1-2): ", 1, 2);
        boolean byFee = (sortOption == 2);
        System.out.println(reportService.buildHistoryReport(parkingManager.getParkingHistoryCopy(), byFee));
    }

    private void handleViewDashboard() {
        try {
            AvailabilitySnapshot snapshot = parkingManager.getAvailabilitySnapshot();
            DashboardStats stats = parkingManager.getDashboardStats();
            String dashboard = reportService.buildDashboardReport(
                    snapshot,
                    stats,
                    parkingManager.getActiveTicketsCopy(),
                    monitor,
                    alertProcessor,
                    monitorLog);
            System.out.println(dashboard);
        } catch (DataStorageException e) {
            System.out.println("\nDashboard error: " + e.getMessage());
        }
    }

    private void handleSaveRecords() {
        boolean back = false;
        while (!back) {
            System.out.println(ConsoleFormatter.subHeader("BACKUP, RESTORE & FILE TOOLS"));
            System.out.println("  1. Export CSV snapshots to " + ParkingConstants.DATA_DIRECTORY + "/");
            System.out.println("  2. Create timestamped backup (Byte Streams)");
            System.out.println("  3. Restore backup files to folder (Byte Streams)");
            System.out.println("  4. Restore missing records from backup into MySQL");
            System.out.println("  5. Analyze parking_history.txt (StreamTokenizer)");
            System.out.println("  6. View session receipts & rate summary (Generics)");
            System.out.println("  7. Back to main menu");
            int subChoice = InputValidator.readIntInRange(scanner, "Choose (1-7): ", 1, 7);

            try {
                switch (subChoice) {
                    case 1:
                        parkingManager.saveAllRecords();
                        System.out.println("Exported CSV backup snapshot to '"
                                + ParkingConstants.DATA_DIRECTORY + "/'. (Primary database: MySQL smartpark_pro)");
                        break;
                    case 2:
                        BackupResult backup = parkingManager.createTimestampedBackup();
                        System.out.println("Backup created cleanly using FileOutputStream:");
                        System.out.println("  Bundle File  : " + backup.getBackupFilePath()
                                + " (" + backup.getBackupSizeBytes() + " bytes)");
                        System.out.println("  CSV Snapshot : " + backup.getSnapshotDirectoryPath());
                        System.out.println("  Counts       : Vehicles=" + backup.getVehicleCount()
                                + ", ActiveTickets=" + backup.getActiveTicketCount()
                                + ", History=" + backup.getHistoryCount()
                                + ", ActivityLogs=" + backup.getActivityLogCount());
                        break;
                    case 3:
                        handleRestoreBackupToFolder();
                        break;
                    case 4:
                        handleRestoreBackupToDatabase();
                        break;
                    case 5:
                        HistoryTokenSummary summary = parkingManager.analyzeHistoryWithStreamTokenizer();
                        System.out.println(summary.formatReport());
                        break;
                    case 6:
                        List<ParkingReceipt> receipts = parkingManager.getSessionReceiptsCopy();
                        System.out.println(CollectionUtils.joinReports(
                                receipts, "SESSION EXIT RECEIPTS (" + receipts.size() + ")"));
                        double totalHourlyRates = CollectionUtils.sumVehicleHourlyRates(
                                parkingManager.getRegisteredVehiclesCopy());
                        System.out.println("  Registered Fleet Hourly Rate Sum (Wildcard ? extends Vehicle): "
                                + ConsoleFormatter.formatCurrency(totalHourlyRates) + "/hr");
                        break;
                    case 7:
                        back = true;
                        break;
                    default:
                        break;
                }
            } catch (DataStorageException e) {
                System.out.println("File/Backup operation failed: " + e.getMessage());
            }
        }
    }

    private void handleRestoreBackupToFolder() throws DataStorageException {
        File selected = chooseBackupFile();
        if (selected == null) {
            return;
        }
        String folderName = InputValidator.readNonEmptyString(
                scanner, "Enter restore folder name under data/backups/ (e.g. restore_test): ");
        File targetDir = new File(ParkingConstants.BACKUP_DIRECTORY, folderName);
        if (targetDir.exists()) {
            System.out.println("Warning: target directory already exists. Existing files will NOT be overwritten.");
        }
        List<String> restored = parkingManager.restoreBackupFilesToDirectory(selected, targetDir, false);
        System.out.println("Restored " + restored.size() + " file(s) using FileInputStream/FileOutputStream:");
        for (String path : restored) {
            System.out.println("  - " + path);
        }
    }

    private void handleRestoreBackupToDatabase() throws DataStorageException {
        File selected = chooseBackupFile();
        if (selected == null) {
            return;
        }
        if (!InputValidator.readYesNo(scanner,
                "Restore missing records from " + selected.getName() + " into MySQL?")) {
            System.out.println("Database restore cancelled.");
            return;
        }
        String summary = parkingManager.restoreMissingRecordsFromBackup(selected);
        System.out.println(summary);
    }

    private File chooseBackupFile() {
        List<File> backups = parkingManager.listBackupFiles();
        if (backups.isEmpty()) {
            System.out.println("No .bak backup files found in '" + ParkingConstants.BACKUP_DIRECTORY + "/'.");
            return null;
        }
        System.out.println("Available Backup Files:");
        for (int i = 0; i < backups.size(); i++) {
            File f = backups.get(i);
            System.out.println("  " + (i + 1) + ". " + f.getName() + " (" + f.length() + " bytes)");
        }
        int idx = InputValidator.readIntInRange(scanner, "Select backup (1-" + backups.size() + "): ", 1, backups.size());
        return backups.get(idx - 1);
    }

    private void handleManageVehiclesAndTickets() {
        boolean back = false;
        while (!back) {
            System.out.println(ConsoleFormatter.subHeader("VEHICLE & TICKET CRUD MANAGEMENT"));
            System.out.println("  1. Register new vehicle (without parking)");
            System.out.println("  2. Search vehicle by vehicle number");
            System.out.println("  3. View all registered vehicles");
            System.out.println("  4. Update vehicle owner & details");
            System.out.println("  5. Delete registered vehicle");
            System.out.println("  6. Delete closed ticket record (preserves history)");
            System.out.println("  7. Back to main menu");
            int subChoice = InputValidator.readIntInRange(scanner, "Choose (1-7): ", 1, 7);

            switch (subChoice) {
                case 1:
                    handleStandaloneVehicleRegistration();
                    break;
                case 2:
                    handleSearchVehicle();
                    break;
                case 3:
                    handleListRegisteredVehicles();
                    break;
                case 4:
                    handleUpdateVehicle();
                    break;
                case 5:
                    handleDeleteVehicle();
                    break;
                case 6:
                    handleDeleteClosedTicket();
                    break;
                case 7:
                    back = true;
                    break;
                default:
                    break;
            }
        }
    }

    private void handleStandaloneVehicleRegistration() {
        System.out.println(ConsoleFormatter.subHeader("REGISTER VEHICLE (MYSQL)"));
        String vehicleNumber = InputValidator.readVehicleNumber(scanner, "Vehicle Number (e.g. MH12AB1234): ");
        Vehicle existing = parkingManager.findRegisteredVehicle(vehicleNumber);
        if (existing != null) {
            System.out.println("Vehicle is already registered: " + existing);
            return;
        }
        Vehicle vehicle = promptForNewVehicle(vehicleNumber);
        try {
            Vehicle saved = parkingManager.registerVehicleOnly(vehicle);
            System.out.println("Vehicle registered in MySQL (ID: " + saved.getVehicleId() + "): " + saved);
        } catch (InvalidVehicleException | DataStorageException e) {
            System.out.println("Registration failed: " + e.getMessage());
        }
    }

    private void handleSearchVehicle() {
        String vehicleNumber = InputValidator.readVehicleNumber(scanner, "Enter Vehicle Number to search: ");
        Vehicle found = parkingManager.findRegisteredVehicle(vehicleNumber);
        if (found == null) {
            System.out.println("No registered vehicle found with number: " + vehicleNumber);
            return;
        }
        System.out.println("\nRegistered Vehicle Found:");
        System.out.println("  DB ID   : " + found.getVehicleId());
        System.out.println("  Number  : " + found.getVehicleNumber());
        System.out.println("  Type    : " + found.getVehicleType());
        System.out.println("  Owner   : " + found.getOwnerName() + " (" + found.getOwnerPhone() + ")");
        System.out.println("  Details : " + found.getSpecificDetail());
    }

    private void handleListRegisteredVehicles() {
        ArrayList<Vehicle> vehicles = parkingManager.getRegisteredVehiclesCopy();
        System.out.println(ConsoleFormatter.subHeader("REGISTERED VEHICLES (" + vehicles.size() + ")"));
        if (vehicles.isEmpty()) {
            System.out.println("  No vehicles registered.");
            return;
        }
        for (Vehicle v : vehicles) {
            System.out.println("  [ID " + v.getVehicleId() + "] " + v + " | Phone: " + v.getOwnerPhone());
        }
    }

    private void handleUpdateVehicle() {
        String vehicleNumber = InputValidator.readVehicleNumber(scanner, "Enter Vehicle Number to update: ");
        Vehicle existing = parkingManager.findRegisteredVehicle(vehicleNumber);
        if (existing == null) {
            System.out.println("Vehicle " + vehicleNumber + " not found.");
            return;
        }
        System.out.println("Current details: " + existing + " | Phone: " + existing.getOwnerPhone());
        String newOwner = InputValidator.readNonEmptyString(scanner, "New Owner Name: ");
        String newPhone = InputValidator.readPhoneNumber(scanner, "New Owner Phone: ");

        String newDetail;
        if (existing instanceof Bike) {
            boolean helmet = InputValidator.readYesNo(scanner, "Has helmet storage?");
            newDetail = String.valueOf(helmet);
        } else if (existing instanceof Car) {
            newDetail = InputValidator.readNonEmptyString(scanner, "New Car Body Type (e.g. Sedan/SUV/Hatchback): ");
        } else {
            double capacity = InputValidator.readPositiveDouble(scanner, "New Truck Load Capacity (tons): ", 50.0);
            newDetail = String.valueOf(capacity);
        }

        try {
            Vehicle updated = parkingManager.updateVehicleDetails(vehicleNumber, newOwner, newPhone, newDetail);
            System.out.println("Vehicle updated in MySQL: " + updated);
        } catch (InvalidVehicleException | DataStorageException e) {
            System.out.println("Update failed: " + e.getMessage());
        }
    }

    private void handleDeleteVehicle() {
        String vehicleNumber = InputValidator.readVehicleNumber(scanner, "Enter Vehicle Number to delete: ");
        if (!InputValidator.readYesNo(scanner, "Confirm deleting vehicle " + vehicleNumber + " from MySQL?")) {
            System.out.println("Deletion cancelled.");
            return;
        }
        try {
            boolean deleted = parkingManager.deleteRegisteredVehicle(vehicleNumber);
            if (deleted) {
                System.out.println("Vehicle " + vehicleNumber + " deleted (completed parking history preserved).");
            } else {
                System.out.println("Vehicle " + vehicleNumber + " was not found.");
            }
        } catch (InvalidVehicleException | DataStorageException e) {
            System.out.println("Delete blocked: " + e.getMessage());
        }
    }

    private void handleDeleteClosedTicket() {
        String ticketId = InputValidator.readNonEmptyString(scanner, "Enter CLOSED Ticket ID to delete (e.g. TKT-1001): ");
        try {
            boolean deleted = parkingManager.deleteClosedTicket(ticketId);
            if (deleted) {
                System.out.println("Closed ticket " + ticketId.toUpperCase() + " deleted (parking history preserved).");
            } else {
                System.out.println("Ticket " + ticketId.toUpperCase() + " could not be deleted.");
            }
        } catch (TicketNotFoundException | DataStorageException e) {
            System.out.println("Delete ticket failed: " + e.getMessage());
        }
    }

    private void handleDurationAndOverstayReports() {
        boolean back = false;
        while (!back) {
            System.out.println(ConsoleFormatter.subHeader("REPORTS & ANALYTICS (DURATION / OVERSTAY / STREAM API)"));
            System.out.println("  1. Parking duration report (Normal / Warning / Overstay)");
            System.out.println("  2. Run 24-hour overstay detection & view alerts");
            System.out.println("  3. Active vehicles sorted by parking duration (Stream API)");
            System.out.println("  4. Filter vehicles by type (Lambda Predicate + Stream API)");
            System.out.println("  5. Filter history by minimum parking fee (Stream API)");
            System.out.println("  6. Latest parking history records (skip & limit pagination)");
            System.out.println("  7. Distinct registered vehicle types summary");
            System.out.println("  8. Select active vehicles by minimum duration (minutes)");
            System.out.println("  9. Back to main menu");
            int subChoice = InputValidator.readIntInRange(scanner, "Choose (1-9): ", 1, 9);

            try {
                switch (subChoice) {
                    case 1:
                        parkingManager.detectAndRecordOverstays();
                        System.out.println(reportService.buildDurationReport(
                                parkingManager.getActiveTicketsCopy(), LocalDateTime.now()));
                        break;
                    case 2:
                        ArrayList<OverstayAlert> newAlerts = parkingManager.detectAndRecordOverstays();
                        if (!newAlerts.isEmpty()) {
                            System.out.println("\nGenerated " + newAlerts.size() + " new overstay alert(s)!");
                        } else {
                            System.out.println("\nNo new duplicate overstay alerts generated.");
                        }
                        System.out.println(reportService.buildOverstayReport(
                                parkingManager.getActiveTicketsCopy(),
                                parkingManager.getGeneratedOverstayAlertsCopy(),
                                LocalDateTime.now()));
                        break;
                    case 3:
                        System.out.println(reportService.buildVehiclesSortedByDurationReport(
                                parkingManager.getActiveTicketsCopy(), LocalDateTime.now()));
                        break;
                    case 4:
                        System.out.println("Select type: 1=BIKE, 2=CAR, 3=TRUCK");
                        int tChoice = InputValidator.readIntInRange(scanner, "Type (1-3): ", 1, 3);
                        String type = tChoice == 1
                                ? ParkingConstants.VEHICLE_TYPE_BIKE
                                : (tChoice == 2 ? ParkingConstants.VEHICLE_TYPE_CAR : ParkingConstants.VEHICLE_TYPE_TRUCK);
                        System.out.println(reportService.buildVehicleTypeReport(
                                parkingManager.getRegisteredVehiclesCopy(),
                                parkingManager.getActiveTicketsCopy(),
                                type));
                        break;
                    case 5:
                        double minFee = InputValidator.readPositiveDouble(scanner, "Minimum fee paid (Rs.): ", 100000.0);
                        System.out.println(reportService.buildHistoryFilteredByFeeReport(
                                parkingManager.getParkingHistoryCopy(), minFee));
                        break;
                    case 6:
                        int skip = InputValidator.readIntInRange(scanner, "Records to skip (0-1000): ", 0, 1000);
                        int limit = InputValidator.readIntInRange(scanner, "Max records to show (1-100): ", 1, 100);
                        System.out.println(reportService.buildLatestHistoryRecordsReport(
                                parkingManager.getParkingHistoryCopy(), skip, limit));
                        break;
                    case 7:
                        System.out.println(reportService.buildDistinctVehicleTypesReport(
                                parkingManager.getRegisteredVehiclesCopy()));
                        break;
                    case 8:
                        int minHours = InputValidator.readIntInRange(scanner, "Minimum parked hours (1-1000): ", 1, 1000);
                        System.out.println(reportService.buildDurationThresholdReport(
                                parkingManager.getActiveTicketsCopy(),
                                minHours * 60L,
                                LocalDateTime.now()));
                        break;
                    case 9:
                        back = true;
                        break;
                    default:
                        break;
                }
            } catch (DataStorageException e) {
                System.out.println("Report error: " + e.getMessage());
            }
        }
    }

    private void handleActivityLogsMenu() {
        boolean back = false;
        while (!back) {
            System.out.println(ConsoleFormatter.subHeader("ACTIVITY LOGS & EXPORT"));
            System.out.println("  1. View persistent activity logs (MySQL)");
            System.out.println("  2. Export activity logs to " + ParkingConstants.ACTIVITY_LOG_FILE);
            System.out.println("  3. Back to main menu");
            int subChoice = InputValidator.readIntInRange(scanner, "Choose (1-3): ", 1, 3);

            try {
                if (subChoice == 1) {
                    ArrayList<ActivityLog> logs = parkingManager.getActivityLogsCopy();
                    System.out.println(reportService.buildActivityLogsReport(logs));
                } else if (subChoice == 2) {
                    int count = parkingManager.exportActivityLogsToFile();
                    System.out.println("Exported " + count + " activity log(s) to '"
                            + ParkingConstants.ACTIVITY_LOG_FILE + "'.");
                } else {
                    back = true;
                }
            } catch (DataStorageException e) {
                System.out.println("Activity log error: " + e.getMessage());
            }
        }
    }

    private boolean handleExitApplication() {
        if (!InputValidator.readYesNo(scanner, "Are you sure you want to exit SmartPark Pro?")) {
            return false;
        }
        try {
            parkingManager.saveAllRecords();
            System.out.println("Backup CSV snapshot exported cleanly. MySQL data is up to date.");
        } catch (DataStorageException e) {
            System.out.println("Warning: could not export backup CSV on exit: " + e.getMessage());
        }
        return true;
    }
}
