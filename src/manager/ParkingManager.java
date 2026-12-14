package manager;

import database.ActivityLogDAO;
import database.DatabaseInitializer;
import database.DatabaseMigrationService;
import database.DatabaseMigrationService.MigrationSummary;
import database.ParkingHistoryDAO;
import database.ParkingSlotDAO;
import database.ParkingTicketDAO;
import database.UserDAO;
import database.VehicleDAO;
import exception.DataStorageException;
import exception.InvalidTimeException;
import exception.InvalidVehicleException;
import exception.NoAvailableSlotException;
import exception.TicketNotFoundException;
import java.io.File;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;
import model.ActivityLog;
import model.AvailabilitySnapshot;
import model.Bike;
import model.Car;
import model.DashboardStats;
import model.OverstayAlert;
import model.ParkingAttendant;
import model.ParkingHistoryRecord;
import model.ParkingReceipt;
import model.ParkingSlot;
import model.ParkingTicket;
import model.Truck;
import model.User;
import model.Vehicle;
import service.FeeCalculator;
import service.FileStorageService;
import service.FileStorageService.BackupContent;
import service.FileStorageService.BackupResult;
import service.FileStorageService.HistoryTokenSummary;
import service.SampleDataLoader;
import util.GenericRepository;
import util.InputValidator;
import util.ParkingConstants;
import util.TicketIdGenerator;

/**
 * Central coordinator for SmartPark Pro parking operations.
 * Uses MySQL (smartpark_pro) as the single authoritative source of truth,
 * with synchronized in-memory caches for fast UI/monitor access.
 */
public class ParkingManager {

    private final ArrayList<User> users;
    private final ArrayList<Vehicle> registeredVehicles;
    private final ArrayList<ParkingTicket> activeTickets;
    private final ArrayList<ParkingHistoryRecord> parkingHistory;
    private final HashMap<String, ParkingTicket> activeTicketById;

    private final ParkingLayout layout;
    private final FeeCalculator feeCalculator;
    private final FileStorageService storageService;

    private final UserDAO userDAO;
    private final VehicleDAO vehicleDAO;
    private final ParkingSlotDAO slotDAO;
    private final ParkingTicketDAO ticketDAO;
    private final ParkingHistoryDAO historyDAO;
    private final ActivityLogDAO activityLogDAO;

    private ParkingAttendant activeAttendant;
    private boolean databaseReady;
    private final ArrayList<OverstayAlert> generatedOverstayAlerts;
    private final GenericRepository<ParkingReceipt> sessionReceiptRepository;

    public ParkingManager() {
        this.users = new ArrayList<>();
        this.registeredVehicles = new ArrayList<>();
        this.activeTickets = new ArrayList<>();
        this.parkingHistory = new ArrayList<>();
        this.activeTicketById = new HashMap<>();
        this.layout = new ParkingLayout();
        this.feeCalculator = new FeeCalculator();
        this.storageService = new FileStorageService();
        this.userDAO = new UserDAO();
        this.vehicleDAO = new VehicleDAO();
        this.slotDAO = new ParkingSlotDAO();
        this.ticketDAO = new ParkingTicketDAO();
        this.historyDAO = new ParkingHistoryDAO();
        this.activityLogDAO = new ActivityLogDAO();
        this.activeAttendant = new ParkingAttendant("USR-100", "Default Gate Attendant", "9800000000", "G1", "Day");
        this.databaseReady = false;
        this.generatedOverstayAlerts = new ArrayList<>();
        this.sessionReceiptRepository = new GenericRepository<>(ParkingReceipt::getReceiptId);
    }

    public synchronized boolean isDatabaseReady() {
        return databaseReady;
    }

    public synchronized void addUser(User user) {
        if (user == null) {
            return;
        }
        if (databaseReady) {
            try {
                userDAO.insertIfNotExists(user);
            } catch (SQLException e) {
                System.err.println("Warning: could not persist user " + user.getUserId() + ": " + e.getMessage());
            }
        }
        for (User existing : users) {
            if (existing.getUserId().equals(user.getUserId())) {
                return;
            }
        }
        users.add(user);
    }

    public synchronized void setActiveAttendant(ParkingAttendant attendant) {
        if (attendant != null) {
            this.activeAttendant = attendant;
            addUser(attendant);
        }
    }

    public synchronized ParkingAttendant getActiveAttendant() {
        return activeAttendant;
    }

    public synchronized void addRegisteredVehicle(Vehicle vehicle) {
        if (vehicle == null) {
            return;
        }
        if (databaseReady) {
            try {
                Vehicle existingDb = vehicleDAO.findByVehicleNumber(vehicle.getVehicleNumber());
                if (existingDb == null) {
                    vehicleDAO.insertIfNotExists(vehicle);
                } else {
                    vehicle.setVehicleId(existingDb.getVehicleId());
                    vehicleDAO.update(vehicle);
                }
            } catch (SQLException e) {
                System.err.println("Warning: could not persist vehicle " + vehicle.getVehicleNumber()
                        + ": " + e.getMessage());
            }
        }
        upsertVehicleCache(vehicle);
    }

    public synchronized void addHistoryRecord(ParkingHistoryRecord record) {
        if (record == null) {
            return;
        }
        if (databaseReady) {
            try {
                historyDAO.insertIfNotExists(record);
            } catch (SQLException e) {
                System.err.println("Warning: could not persist history record " + record.getTicketId()
                        + ": " + e.getMessage());
            }
        }
        for (ParkingHistoryRecord existing : parkingHistory) {
            if (existing.getTicketId().equals(record.getTicketId())) {
                return;
            }
        }
        parkingHistory.add(record);
    }

    /**
     * Used during initial sample-data seeding with explicit historical entry times.
     */
    public synchronized void seedActiveParking(Vehicle vehicle, LocalDateTime entryTime) {
        try {
            addRegisteredVehicle(vehicle);
            ParkingSlot slot = layout.findAvailableSlot(vehicle);
            slot.assignVehicle(vehicle.getVehicleNumber());
            String ticketId = TicketIdGenerator.nextTicketId();
            ParkingTicket ticket = new ParkingTicket(
                    ticketId, vehicle, slot, activeAttendant.getName(), entryTime);
            if (databaseReady) {
                ticketDAO.insertIfNotExists(ticket);
            }
            activeTickets.add(ticket);
            activeTicketById.put(ticketId, ticket);
        } catch (NoAvailableSlotException | SQLException ignored) {
            // Sample seeding assumes sufficient initial capacity
        }
    }

    /**
     * Standalone Vehicle CREATE: registers a vehicle in MySQL without parking it.
     */
    public synchronized Vehicle registerVehicleOnly(Vehicle vehicle)
            throws InvalidVehicleException, DataStorageException {
        validateVehicleInput(vehicle);
        if (!databaseReady) {
            throw new DataStorageException("Database is not initialized.");
        }
        try {
            Vehicle created = vehicleDAO.create(vehicle);
            upsertVehicleCache(created);
            logActivitySafe("VEHICLE_REGISTERED", created.getVehicleNumber(),
                    "Registered " + created.getVehicleType() + " owned by " + created.getOwnerName());
            return created;
        } catch (SQLException e) {
            throw new DataStorageException("Failed to register vehicle in MySQL: " + e.getMessage(), e);
        }
    }

    /**
     * Vehicle UPDATE: updates owner info and vehicle-specific detail in MySQL.
     */
    public synchronized Vehicle updateVehicleDetails(
            String vehicleNumber,
            String newOwnerName,
            String newOwnerPhone,
            String newDetail) throws InvalidVehicleException, DataStorageException {
        String normalized = InputValidator.normalizeVehicleNumber(vehicleNumber);
        if (!InputValidator.isValidVehicleNumber(normalized)) {
            throw new InvalidVehicleException("Invalid vehicle number: " + vehicleNumber);
        }
        if (newOwnerName == null || newOwnerName.trim().isEmpty()) {
            throw new InvalidVehicleException("Owner name cannot be empty.");
        }
        if (!InputValidator.isValidPhoneNumber(newOwnerPhone)) {
            throw new InvalidVehicleException("Owner phone must be 7 to 15 digits.");
        }

        try {
            Vehicle vehicle = vehicleDAO.findByVehicleNumber(normalized);
            if (vehicle == null) {
                throw new InvalidVehicleException("Vehicle " + normalized + " is not registered.");
            }
            vehicle.setOwnerName(newOwnerName.trim());
            vehicle.setOwnerPhone(newOwnerPhone.trim());

            if (newDetail != null && !newDetail.trim().isEmpty()) {
                applyVehicleSpecificDetail(vehicle, newDetail.trim());
            }

            vehicleDAO.update(vehicle);
            upsertVehicleCache(vehicle);
            syncActiveTicketVehicleCache(vehicle);
            logActivitySafe("VEHICLE_UPDATED", normalized,
                    "Updated owner/details for " + normalized + " (" + vehicle.getOwnerName() + ")");
            return vehicle;
        } catch (SQLException e) {
            throw new DataStorageException("Failed to update vehicle in MySQL: " + e.getMessage(), e);
        }
    }

    /**
     * Vehicle DELETE: deletes a vehicle from MySQL only when business rules allow it
     * (cannot delete if currently parked). Completed parking_history is preserved.
     */
    public synchronized boolean deleteRegisteredVehicle(String vehicleNumber)
            throws InvalidVehicleException, DataStorageException {
        String normalized = InputValidator.normalizeVehicleNumber(vehicleNumber);
        if (!InputValidator.isValidVehicleNumber(normalized)) {
            throw new InvalidVehicleException("Invalid vehicle number: " + vehicleNumber);
        }

        try {
            boolean deleted = vehicleDAO.deleteByVehicleNumber(normalized);
            if (deleted) {
                Iterator<Vehicle> it = registeredVehicles.iterator();
                while (it.hasNext()) {
                    if (it.next().getVehicleNumber().equals(normalized)) {
                        it.remove();
                        break;
                    }
                }
                logActivitySafe("VEHICLE_DELETED", normalized,
                        "Deleted registered vehicle " + normalized + " (parking history preserved)");
            }
            return deleted;
        } catch (SQLException e) {
            throw new DataStorageException("Failed to delete vehicle from MySQL: " + e.getMessage(), e);
        }
    }

    /**
     * Ticket DELETE: deletes a CLOSED ticket from MySQL while preserving parking_history.
     */
    public synchronized boolean deleteClosedTicket(String ticketId)
            throws TicketNotFoundException, DataStorageException {
        if (ticketId == null || ticketId.trim().isEmpty()) {
            throw new TicketNotFoundException("Ticket ID cannot be empty.");
        }
        String normalizedId = ticketId.trim().toUpperCase();
        try {
            boolean deleted = ticketDAO.deleteClosedTicket(normalizedId);
            if (deleted) {
                logActivitySafe("TICKET_DELETED", null,
                        "Deleted closed ticket " + normalizedId + " (history preserved)");
            }
            return deleted;
        } catch (SQLException e) {
            throw new DataStorageException("Failed to delete ticket from MySQL: " + e.getMessage(), e);
        }
    }

    /**
     * Critical section: validates vehicle, assigns a compatible slot, and creates an active ticket in MySQL.
     */
    public synchronized ParkingTicket registerAndParkVehicle(Vehicle vehicle)
            throws InvalidVehicleException, NoAvailableSlotException, DataStorageException {
        validateVehicleInput(vehicle);

        ParkingTicket alreadyParked = findActiveTicketByVehicleInternal(vehicle.getVehicleNumber());
        if (alreadyParked != null) {
            throw new InvalidVehicleException(
                    "Vehicle " + vehicle.getVehicleNumber()
                            + " is already parked at slot " + alreadyParked.getSlot().getSlotId()
                            + " (Ticket " + alreadyParked.getTicketId() + ").");
        }

        try {
            if (vehicleDAO.hasActiveTicket(vehicle.getVehicleNumber())) {
                throw new InvalidVehicleException(
                        "Vehicle " + vehicle.getVehicleNumber() + " already has an active ticket in database.");
            }

            // Check slot availability BEFORE mutating DB or registry state
            ParkingSlot slot = layout.findAvailableSlot(vehicle);

            Vehicle existingDb = vehicleDAO.findByVehicleNumber(vehicle.getVehicleNumber());
            boolean newlyRegistered = false;
            if (existingDb == null) {
                vehicleDAO.create(vehicle);
                newlyRegistered = true;
            } else {
                vehicle.setVehicleId(existingDb.getVehicleId());
                vehicle.setRegistrationDate(existingDb.getRegistrationDate());
                vehicleDAO.update(vehicle);
            }
            upsertVehicleCache(vehicle);

            String ticketId = TicketIdGenerator.nextTicketId();
            slot.assignVehicle(vehicle.getVehicleNumber());
            LocalDateTime entryTime = LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS);
            ParkingTicket ticket = new ParkingTicket(
                    ticketId, vehicle, slot, activeAttendant.getName(), entryTime);

            try {
                ticketDAO.createTicket(ticket);
            } catch (SQLException e) {
                slot.release();
                throw e;
            }

            activeTickets.add(ticket);
            activeTicketById.put(ticketId, ticket);

            if (newlyRegistered) {
                logActivitySafe("VEHICLE_REGISTERED", vehicle.getVehicleNumber(),
                        "Registered " + vehicle.getVehicleType() + " (" + vehicle.getOwnerName() + ")");
            }
            logActivitySafe("VEHICLE_ENTRY", vehicle.getVehicleNumber(),
                    "Vehicle entered via Gate " + activeAttendant.getGateNumber());
            logActivitySafe("SLOT_ALLOCATED", vehicle.getVehicleNumber(),
                    "Assigned slot " + slot.getSlotId() + " (" + slot.getSlotType() + ")");
            logActivitySafe("TICKET_GENERATED", vehicle.getVehicleNumber(),
                    "Generated ticket " + ticketId + " by " + activeAttendant.getName());
            return ticket;
        } catch (SQLException e) {
            throw new DataStorageException("Failed to persist parking entry in MySQL: " + e.getMessage(), e);
        }
    }

    /**
     * Finds an active ticket by either Ticket ID (via HashMap) or Vehicle Number.
     */
    public synchronized ParkingTicket findActiveTicket(String query) throws TicketNotFoundException {
        if (query == null || query.trim().isEmpty()) {
            throw new TicketNotFoundException("Search query cannot be empty.");
        }
        String normalized = query.trim().toUpperCase();
        ParkingTicket byId = activeTicketById.get(normalized);
        if (byId != null && byId.isActive()) {
            return byId;
        }

        String vehicleNorm = InputValidator.normalizeVehicleNumber(normalized);
        ParkingTicket byVehicle = findActiveTicketByVehicleInternal(vehicleNorm);
        if (byVehicle != null) {
            return byVehicle;
        }

        throw new TicketNotFoundException("No active parking ticket found for '" + query.trim() + "'.");
    }

    /**
     * Critical section: calculates parking fee, closes the ticket in MySQL,
     * frees the slot, and records the completed trip in parking_history.
     */
    public synchronized ParkingReceipt exitVehicle(String ticketOrVehicleQuery)
            throws TicketNotFoundException, InvalidTimeException, DataStorageException {
        ParkingTicket ticket = findActiveTicket(ticketOrVehicleQuery);
        LocalDateTime exitTime = LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS);
        if (exitTime.isBefore(ticket.getEntryTime())
                && ChronoUnit.SECONDS.between(exitTime, ticket.getEntryTime()) <= 1) {
            exitTime = ticket.getEntryTime();
        }

        ParkingReceipt receipt = feeCalculator.calculateAndBuildReceipt(
                ticket.getTicketId(),
                ticket.getVehicle(),
                ticket.getSlot().getSlotId(),
                ticket.getEntryTime(),
                exitTime);

        ParkingHistoryRecord historyRecord = new ParkingHistoryRecord(
                ticket.getTicketId(),
                ticket.getVehicle().getVehicleNumber(),
                ticket.getVehicle().getVehicleType(),
                ticket.getSlot().getSlotId(),
                ticket.getEntryTime(),
                exitTime,
                receipt.getTotalMinutes(),
                receipt.getBilledHours(),
                receipt.getTotalFee());

        try {
            ticketDAO.closeTicketWithHistory(
                    ticket.getTicketId(),
                    exitTime,
                    receipt.getTotalFee(),
                    ticket.getSlot().getSlotId(),
                    historyRecord);
        } catch (SQLException e) {
            throw new DataStorageException("Failed to process vehicle exit in MySQL: " + e.getMessage(), e);
        }

        ticket.markExited(exitTime, receipt.getTotalFee());
        ticket.getSlot().release();
        removeActiveTicketInternal(ticket);
        parkingHistory.add(0, historyRecord);
        sessionReceiptRepository.addOrReplace(receipt);

        logActivitySafe("VEHICLE_EXIT", ticket.getVehicle().getVehicleNumber(),
                "Exited slot " + receipt.getSlotId() + " (Ticket " + ticket.getTicketId() + ")");
        logActivitySafe("FEE_CALCULATED", ticket.getVehicle().getVehicleNumber(),
                String.format("Fee collected: Rs. %.2f for %d min (%d billed hr)",
                        receipt.getTotalFee(), receipt.getTotalMinutes(), receipt.getBilledHours()));
        return receipt;
    }

    /**
     * Scans all active tickets for 24-hour+ stays, updates status to OVERSTAY in MySQL,
     * prevents duplicate alerts, and never automatically releases overstay vehicles.
     */
    public synchronized ArrayList<OverstayAlert> detectAndRecordOverstays() throws DataStorageException {
        ArrayList<OverstayAlert> newlyGenerated = new ArrayList<>();
        LocalDateTime now = LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS);

        for (ParkingTicket ticket : activeTickets) {
            if (!ticket.isActive() || !ticket.isOverstay(now)) {
                continue;
            }
            ticket.setParkingStatus(ParkingConstants.TICKET_STATUS_OVERSTAY);

            if (ticket.isOverstayAlerted()) {
                continue;
            }

            long minutes = ticket.getElapsedMinutes(now);
            String formattedDuration = OverstayAlert.formatMinutes(minutes);
            String detectDesc = "Vehicle exceeded 24h limit (" + formattedDuration
                    + ") at slot " + ticket.getSlot().getSlotId() + " [Ticket " + ticket.getTicketId() + "]";
            String alertDesc = "OVERSTAY ALERT for " + ticket.getVehicle().getVehicleNumber()
                    + " (Owner: " + ticket.getVehicle().getOwnerName()
                    + ", Slot: " + ticket.getSlot().getSlotId()
                    + ", Duration: " + formattedDuration + ") - manual exit required";

            boolean triggered = true;
            if (databaseReady) {
                try {
                    triggered = ticketDAO.markTicketOverstayWithLogs(
                            ticket.getTicketId(),
                            ticket.getVehicle().getVehicleNumber(),
                            detectDesc,
                            alertDesc,
                            now);
                } catch (SQLException e) {
                    throw new DataStorageException("Failed to record overstay status in MySQL: " + e.getMessage(), e);
                }
            }

            ticket.setOverstayAlerted(true);
            if (triggered) {
                OverstayAlert alert = new OverstayAlert(
                        ticket.getTicketId(),
                        ticket.getVehicle().getVehicleNumber(),
                        ticket.getVehicle().getOwnerName(),
                        ticket.getSlot().getSlotId(),
                        ticket.getEntryTime(),
                        minutes,
                        now);
                newlyGenerated.add(alert);
                generatedOverstayAlerts.add(alert);
            }
        }
        return newlyGenerated;
    }

    public synchronized ArrayList<OverstayAlert> getGeneratedOverstayAlertsCopy() {
        return new ArrayList<>(generatedOverstayAlerts);
    }

    /**
     * Producer helper used by ParkingMonitor: identifies active 24h+ vehicles
     * that have not yet been alerted and builds OverstayAlert objects for AlertQueue.
     */
    public synchronized ArrayList<OverstayAlert> scanPendingOverstayAlerts() {
        ArrayList<OverstayAlert> pending = new ArrayList<>();
        LocalDateTime now = LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS);
        for (ParkingTicket ticket : activeTickets) {
            if (!ticket.isActive() || !ticket.isOverstay(now) || ticket.isOverstayAlerted()) {
                continue;
            }
            ticket.setParkingStatus(ParkingConstants.TICKET_STATUS_OVERSTAY);
            long minutes = ticket.getElapsedMinutes(now);
            pending.add(new OverstayAlert(
                    ticket.getTicketId(),
                    ticket.getVehicle().getVehicleNumber(),
                    ticket.getVehicle().getOwnerName(),
                    ticket.getSlot().getSlotId(),
                    ticket.getEntryTime(),
                    minutes,
                    now));
        }
        return pending;
    }

    /**
     * Consumer helper used by AlertProcessorThread: persists OVERSTAY status and
     * activity log entries atomically in MySQL while preventing duplicates.
     */
    public synchronized boolean processOverstayAlertFromConsumer(OverstayAlert alert)
            throws DataStorageException {
        if (alert == null) {
            return false;
        }
        ParkingTicket ticket = activeTicketById.get(alert.getTicketId());
        if (ticket == null || !ticket.isActive() || ticket.isOverstayAlerted()) {
            return false;
        }

        String formattedDuration = alert.getFormattedDuration();
        String detectDesc = "Vehicle exceeded 24h limit (" + formattedDuration
                + ") at slot " + alert.getSlotId() + " [Ticket " + alert.getTicketId() + "]";
        String alertDesc = "OVERSTAY ALERT (Consumer) for " + alert.getVehicleNumber()
                + " (Owner: " + alert.getOwnerName()
                + ", Slot: " + alert.getSlotId()
                + ", Duration: " + formattedDuration + ") - manual exit required";

        boolean triggered = true;
        if (databaseReady) {
            try {
                triggered = ticketDAO.markTicketOverstayWithLogs(
                        ticket.getTicketId(),
                        ticket.getVehicle().getVehicleNumber(),
                        detectDesc,
                        alertDesc,
                        alert.getDetectedAt());
            } catch (SQLException e) {
                throw new DataStorageException("Consumer failed to record overstay alert in MySQL: "
                        + e.getMessage(), e);
            }
        }

        ticket.setParkingStatus(ParkingConstants.TICKET_STATUS_OVERSTAY);
        ticket.setOverstayAlerted(true);
        if (triggered) {
            generatedOverstayAlerts.add(alert);
        }
        return triggered;
    }

    public synchronized DashboardStats getDashboardStats() throws DataStorageException {
        detectAndRecordOverstays();
        if (!databaseReady) {
            int overstay = 0;
            for (ParkingTicket t : activeTickets) {
                if (ParkingConstants.TICKET_STATUS_OVERSTAY.equalsIgnoreCase(t.getParkingStatus())) {
                    overstay++;
                }
            }
            double totalRev = 0.0;
            for (ParkingHistoryRecord h : parkingHistory) {
                totalRev += h.getFeePaid();
            }
            return new DashboardStats(
                    registeredVehicles.size(),
                    activeTickets.size(),
                    users.size(),
                    overstay,
                    0,
                    0,
                    0.0,
                    parkingHistory.size(),
                    totalRev);
        }

        try {
            return new DashboardStats(
                    vehicleDAO.count(),
                    activeTickets.size(),
                    userDAO.count(),
                    ticketDAO.countOverstayActiveTickets(),
                    ticketDAO.countTodayEntries(),
                    historyDAO.countTodayExits(),
                    historyDAO.getTodayRevenue(),
                    historyDAO.count(),
                    historyDAO.getTotalRevenue());
        } catch (SQLException e) {
            throw new DataStorageException("Failed to fetch dashboard statistics from MySQL: " + e.getMessage(), e);
        }
    }

    public synchronized int exportActivityLogsToFile() throws DataStorageException {
        ArrayList<ActivityLog> logs = getActivityLogsCopy();
        storageService.exportActivityLogs(logs);
        return logs.size();
    }

    public synchronized List<ParkingReceipt> getSessionReceiptsCopy() {
        return sessionReceiptRepository.getAllCopy();
    }

    public synchronized BackupResult createTimestampedBackup() throws DataStorageException {
        ArrayList<ActivityLog> logs = databaseReady ? getActivityLogsCopy() : new ArrayList<>();
        BackupResult result = storageService.createTimestampedBackup(
                users, registeredVehicles, activeTickets, parkingHistory, logs);
        logActivitySafe("BACKUP_CREATED", null,
                "Created byte-stream backup " + result.getBackupFilePath()
                        + " (" + result.getBackupSizeBytes() + " bytes)");
        return result;
    }

    public synchronized List<File> listBackupFiles() {
        return storageService.listBackupFiles();
    }

    public synchronized BackupContent readBackupBundle(File backupFile) throws DataStorageException {
        return storageService.readBackupBundle(backupFile);
    }

    public synchronized List<String> restoreBackupFilesToDirectory(
            File backupFile,
            File targetDirectory,
            boolean allowOverwrite) throws DataStorageException {
        return storageService.restoreBackupFilesToDirectory(backupFile, targetDirectory, allowOverwrite);
    }

    /**
     * Restores missing records from a byte-stream .bak file into MySQL idempotently.
     * Existing database rows are preserved and never overwritten or deleted.
     */
    public synchronized String restoreMissingRecordsFromBackup(File backupFile) throws DataStorageException {
        if (!databaseReady) {
            throw new DataStorageException("MySQL database is not initialized.");
        }
        BackupContent content = storageService.readBackupBundle(backupFile);
        ArrayList<String> warnings = new ArrayList<>();

        int usersRestored = 0;
        int vehiclesRestored = 0;
        int ticketsRestored = 0;
        int historyRestored = 0;

        try {
            ArrayList<User> parsedUsers = storageService.parseUsersFromCsvText(content.getUsersCsv());
            for (User u : parsedUsers) {
                if (userDAO.insertIfNotExists(u)) {
                    usersRestored++;
                }
            }

            ArrayList<Vehicle> parsedVehicles =
                    storageService.parseVehiclesFromCsvText(content.getVehiclesCsv(), warnings);
            for (Vehicle v : parsedVehicles) {
                if (vehicleDAO.insertIfNotExists(v)) {
                    vehiclesRestored++;
                }
            }

            ArrayList<Vehicle> allDbVehicles = vehicleDAO.findAll();
            ParkingLayout tempLayout = new ParkingLayout();
            ArrayList<ParkingTicket> parsedTickets = storageService.parseActiveTicketsFromCsvText(
                    content.getActiveTicketsCsv(), tempLayout, allDbVehicles, warnings);
            for (ParkingTicket t : parsedTickets) {
                if (ticketDAO.insertIfNotExists(t)) {
                    ticketsRestored++;
                }
            }

            ArrayList<ParkingHistoryRecord> parsedHistory =
                    storageService.parseHistoryFromCsvText(content.getHistoryCsv(), warnings);
            for (ParkingHistoryRecord record : parsedHistory) {
                if (historyDAO.insertIfNotExists(record)) {
                    historyRestored++;
                }
            }

            reloadFromDatabase();
            logActivitySafe("BACKUP_RESTORED", null,
                    String.format("Idempotent restore from %s (+%d users, +%d vehicles, +%d tickets, +%d history)",
                            backupFile.getName(), usersRestored, vehiclesRestored, ticketsRestored, historyRestored));

            return String.format(
                    "Restored missing records from %s: users=+%d, vehicles=+%d, activeTickets=+%d, history=+%d (warnings=%d)",
                    backupFile.getName(), usersRestored, vehiclesRestored, ticketsRestored, historyRestored,
                    warnings.size());
        } catch (SQLException e) {
            throw new DataStorageException("Failed to restore backup into MySQL: " + e.getMessage(), e);
        }
    }

    public synchronized HistoryTokenSummary analyzeHistoryWithStreamTokenizer() throws DataStorageException {
        File historyFile = new File(ParkingConstants.HISTORY_FILE);
        if (!historyFile.exists()) {
            saveAllRecords();
        }
        return storageService.analyzeHistoryWithStreamTokenizer(ParkingConstants.HISTORY_FILE);
    }

    public synchronized Vehicle findRegisteredVehicle(String vehicleNumber) {
        String normalized = InputValidator.normalizeVehicleNumber(vehicleNumber);
        if (databaseReady) {
            try {
                Vehicle dbVehicle = vehicleDAO.findByVehicleNumber(normalized);
                if (dbVehicle != null) {
                    upsertVehicleCache(dbVehicle);
                }
                return dbVehicle;
            } catch (SQLException e) {
                System.err.println("Warning: DB lookup failed, using cache: " + e.getMessage());
            }
        }
        return findRegisteredVehicleInternal(normalized);
    }

    public synchronized ParkingTicket findTicketByIdInDb(String ticketId) throws DataStorageException {
        try {
            return ticketDAO.findByTicketId(ticketId);
        } catch (SQLException e) {
            throw new DataStorageException("Failed to query ticket in MySQL: " + e.getMessage(), e);
        }
    }

    /**
     * Read-only synchronized snapshot used by both ConsoleUI and ParkingMonitor.
     */
    public synchronized AvailabilitySnapshot getAvailabilitySnapshot() {
        return layout.createSnapshot(activeTickets.size());
    }

    public synchronized ParkingLayout getLayout() {
        return layout;
    }

    public synchronized ArrayList<ParkingTicket> getActiveTicketsCopy() {
        return new ArrayList<>(activeTickets);
    }

    public synchronized ArrayList<ParkingHistoryRecord> getParkingHistoryCopy() {
        return new ArrayList<>(parkingHistory);
    }

    public synchronized ArrayList<Vehicle> getRegisteredVehiclesCopy() {
        return new ArrayList<>(registeredVehicles);
    }

    public synchronized ArrayList<User> getUsersCopy() {
        return new ArrayList<>(users);
    }

    /**
     * Filters registered vehicles using a caller-supplied Lambda Predicate.
     */
    public synchronized List<Vehicle> filterVehicles(Predicate<Vehicle> predicate) {
        return registeredVehicles.stream()
                .filter(predicate)
                .toList();
    }

    /**
     * Filters active parking tickets using a Lambda Predicate (e.g., duration or type).
     */
    public synchronized List<ParkingTicket> filterActiveTickets(Predicate<ParkingTicket> predicate) {
        return activeTickets.stream()
                .filter(predicate)
                .toList();
    }

    /**
     * Filters parking history records using a Lambda Predicate (e.g., minimum fee).
     */
    public synchronized List<ParkingHistoryRecord> filterParkingHistory(Predicate<ParkingHistoryRecord> predicate) {
        return parkingHistory.stream()
                .filter(predicate)
                .toList();
    }

    /**
     * Applies a Consumer action to every active ticket matching a Predicate.
     */
    public synchronized void forEachMatchingTicket(
            Predicate<ParkingTicket> filter,
            Consumer<ParkingTicket> action) {
        activeTickets.stream()
                .filter(filter)
                .forEach(action);
    }

    public synchronized ArrayList<ActivityLog> getActivityLogsCopy() throws DataStorageException {
        try {
            return activityLogDAO.findAll();
        } catch (SQLException e) {
            throw new DataStorageException("Failed to load activity logs from MySQL: " + e.getMessage(), e);
        }
    }

    public synchronized int getTodayEntriesCount() {
        if (!databaseReady) {
            return 0;
        }
        try {
            return ticketDAO.countTodayEntries();
        } catch (SQLException e) {
            return 0;
        }
    }

    public synchronized int getTodayExitsCount() {
        if (!databaseReady) {
            return 0;
        }
        try {
            return historyDAO.countTodayExits();
        } catch (SQLException e) {
            return 0;
        }
    }

    public synchronized double getTodayRevenue() {
        if (!databaseReady) {
            return 0.0;
        }
        try {
            return historyDAO.getTodayRevenue();
        } catch (SQLException e) {
            return 0.0;
        }
    }

    /**
     * Exports a CSV backup snapshot of authoritative MySQL data into data/.
     */
    public synchronized void saveAllRecords() throws DataStorageException {
        storageService.saveAll(registeredVehicles, activeTickets, parkingHistory);
    }

    /**
     * Initializes MySQL schema, migrates legacy CSV data if DB is empty,
     * seeds sample data only if both DB and CSV are empty, and loads authoritative DB state.
     */
    public synchronized ArrayList<String> initializeData() throws DataStorageException {
        ArrayList<String> warnings = new ArrayList<>();
        try {
            DatabaseInitializer.initializeDatabase();
            databaseReady = true;

            boolean dbHasData = vehicleDAO.count() > 0
                    || ticketDAO.countAll() > 0
                    || historyDAO.count() > 0;

            if (!dbHasData && storageService.hasAnySavedFiles()) {
                MigrationSummary summary = new DatabaseMigrationService()
                        .migrateFromTextFiles(storageService, activeAttendant);
                warnings.addAll(summary.getWarnings());
            } else if (!dbHasData && userDAO.count() == 0) {
                new SampleDataLoader().loadSampleData(this);
            } else {
                userDAO.insertIfNotExists(activeAttendant);
            }

            reloadFromDatabase();
            detectAndRecordOverstays();
            return warnings;
        } catch (SQLException e) {
            databaseReady = false;
            throw new DataStorageException("MySQL initialization failed: " + e.getMessage(), e);
        }
    }

    /**
     * Reloads all in-memory collections from MySQL to maintain a single source of truth.
     */
    public synchronized void reloadFromDatabase() throws SQLException {
        users.clear();
        registeredVehicles.clear();
        activeTickets.clear();
        activeTicketById.clear();
        parkingHistory.clear();
        layout.resetAllSlots();

        slotDAO.syncSlotStatusesFromTickets();

        ArrayList<User> dbUsers = userDAO.findAll();
        users.addAll(dbUsers);
        for (User u : dbUsers) {
            TicketIdGenerator.syncUserSequence(u.getUserId());
            if (u instanceof ParkingAttendant attendant
                    && !"USR-100".equals(attendant.getUserId())) {
                activeAttendant = attendant;
                break;
            }
        }
        if (users.isEmpty()) {
            users.add(activeAttendant);
            userDAO.insertIfNotExists(activeAttendant);
        }

        registeredVehicles.addAll(vehicleDAO.findAll());

        ArrayList<ParkingTicket> dbTickets = ticketDAO.findActiveTickets();
        for (ParkingTicket dbTicket : dbTickets) {
            ParkingSlot layoutSlot = layout.findSlotById(dbTicket.getSlot().getSlotId());
            ParkingSlot boundSlot = layoutSlot != null ? layoutSlot : dbTicket.getSlot();
            boundSlot.assignVehicle(dbTicket.getVehicle().getVehicleNumber());

            ParkingTicket boundTicket = new ParkingTicket(
                    dbTicket.getTicketId(),
                    dbTicket.getVehicle(),
                    boundSlot,
                    dbTicket.getAttendantName(),
                    dbTicket.getEntryTime());
            boundTicket.setParkingFee(dbTicket.getParkingFee());
            boundTicket.setOverstayAlerted(dbTicket.isOverstayAlerted());
            boundTicket.setParkingStatus(dbTicket.getParkingStatus());

            activeTickets.add(boundTicket);
            activeTicketById.put(boundTicket.getTicketId(), boundTicket);
            TicketIdGenerator.syncTicketSequence(boundTicket.getTicketId());
        }

        ArrayList<ParkingHistoryRecord> dbHistory = historyDAO.findAll();
        parkingHistory.addAll(dbHistory);
        for (ParkingHistoryRecord record : dbHistory) {
            TicketIdGenerator.syncTicketSequence(record.getTicketId());
        }
    }

    private void validateVehicleInput(Vehicle vehicle) throws InvalidVehicleException {
        if (vehicle == null || !InputValidator.isValidVehicleNumber(vehicle.getVehicleNumber())) {
            throw new InvalidVehicleException("Valid vehicle details are required.");
        }
        if (!InputValidator.isValidVehicleType(vehicle.getVehicleType())) {
            throw new InvalidVehicleException("Unsupported vehicle type: " + vehicle.getVehicleType());
        }
    }

    private void applyVehicleSpecificDetail(Vehicle vehicle, String detail) throws InvalidVehicleException {
        if (vehicle instanceof Bike bike) {
            bike.setHasHelmetStorage(Boolean.parseBoolean(detail));
        } else if (vehicle instanceof Car car) {
            car.setBodyType(detail);
        } else if (vehicle instanceof Truck truck) {
            try {
                double tons = Double.parseDouble(detail);
                if (tons <= 0 || tons > 50.0) {
                    throw new InvalidVehicleException("Truck load capacity must be between 0 and 50 tons.");
                }
                truck.setLoadCapacityTons(tons);
            } catch (NumberFormatException e) {
                throw new InvalidVehicleException("Invalid truck capacity value: " + detail);
            }
        }
    }

    private void upsertVehicleCache(Vehicle vehicle) {
        Vehicle existing = findRegisteredVehicleInternal(vehicle.getVehicleNumber());
        if (existing == null) {
            registeredVehicles.add(vehicle);
        } else {
            int idx = registeredVehicles.indexOf(existing);
            if (idx >= 0) {
                registeredVehicles.set(idx, vehicle);
            }
        }
    }

    private void syncActiveTicketVehicleCache(Vehicle updated) {
        for (ParkingTicket t : activeTickets) {
            if (t.getVehicle().getVehicleNumber().equals(updated.getVehicleNumber())) {
                t.getVehicle().setOwnerName(updated.getOwnerName());
                t.getVehicle().setOwnerPhone(updated.getOwnerPhone());
            }
        }
    }

    private void logActivitySafe(String activityType, String vehicleNumber, String description) {
        if (!databaseReady) {
            return;
        }
        try {
            activityLogDAO.insert(new ActivityLog(activityType, vehicleNumber, description));
        } catch (SQLException e) {
            System.err.println("Warning: failed to log activity (" + activityType + "): " + e.getMessage());
        }
    }

    private Vehicle findRegisteredVehicleInternal(String vehicleNumber) {
        for (int i = 0; i < registeredVehicles.size(); i++) {
            Vehicle v = registeredVehicles.get(i);
            if (v.getVehicleNumber().equals(vehicleNumber)) {
                return v;
            }
        }
        return null;
    }

    private ParkingTicket findActiveTicketByVehicleInternal(String vehicleNumber) {
        for (int i = 0; i < activeTickets.size(); i++) {
            ParkingTicket t = activeTickets.get(i);
            if (t.isActive() && t.getVehicle().getVehicleNumber().equals(vehicleNumber)) {
                return t;
            }
        }
        return null;
    }

    private void removeActiveTicketInternal(ParkingTicket ticket) {
        activeTicketById.remove(ticket.getTicketId());
        Iterator<ParkingTicket> iterator = activeTickets.iterator();
        while (iterator.hasNext()) {
            if (iterator.next().getTicketId().equals(ticket.getTicketId())) {
                iterator.remove();
                break;
            }
        }
    }
}
