package database;

import exception.DataStorageException;
import java.sql.SQLException;
import java.util.ArrayList;
import manager.ParkingLayout;
import model.ParkingAttendant;
import model.ParkingHistoryRecord;
import model.ParkingTicket;
import model.Vehicle;
import service.FileStorageService;
import util.TicketIdGenerator;

/**
 * Migrates existing CSV records from data/ into MySQL idempotently without creating duplicates.
 * Existing text files are only read and are never deleted or overwritten by migration.
 */
public class DatabaseMigrationService {

    private final UserDAO userDAO;
    private final VehicleDAO vehicleDAO;
    private final ParkingSlotDAO slotDAO;
    private final ParkingTicketDAO ticketDAO;
    private final ParkingHistoryDAO historyDAO;

    public DatabaseMigrationService() {
        this.userDAO = new UserDAO();
        this.vehicleDAO = new VehicleDAO();
        this.slotDAO = new ParkingSlotDAO();
        this.ticketDAO = new ParkingTicketDAO();
        this.historyDAO = new ParkingHistoryDAO();
    }

    public MigrationSummary migrateFromTextFiles(FileStorageService fileStorage, ParkingAttendant defaultAttendant)
            throws DataStorageException, SQLException {
        MigrationSummary summary = new MigrationSummary();
        if (defaultAttendant != null && userDAO.insertIfNotExists(defaultAttendant)) {
            summary.usersInserted++;
        }

        if (fileStorage == null || !fileStorage.hasAnySavedFiles()) {
            return summary;
        }

        ArrayList<String> warnings = new ArrayList<>();
        ArrayList<Vehicle> csvVehicles = fileStorage.loadVehicles(warnings);
        for (Vehicle v : csvVehicles) {
            if (vehicleDAO.insertIfNotExists(v)) {
                summary.vehiclesInserted++;
            } else {
                summary.vehiclesSkipped++;
            }
        }

        // Load all vehicles from DB so vehicle_id is populated for FK resolution
        ArrayList<Vehicle> dbVehicles = vehicleDAO.findAll();
        ParkingLayout tempLayout = new ParkingLayout();
        ArrayList<ParkingTicket> csvTickets = fileStorage.loadActiveTickets(tempLayout, dbVehicles, warnings);
        for (ParkingTicket t : csvTickets) {
            if (ticketDAO.insertIfNotExists(t)) {
                summary.ticketsInserted++;
            } else {
                summary.ticketsSkipped++;
            }
            TicketIdGenerator.syncTicketSequence(t.getTicketId());
        }

        ArrayList<ParkingHistoryRecord> csvHistory = fileStorage.loadHistory(warnings);
        for (ParkingHistoryRecord record : csvHistory) {
            if (historyDAO.insertIfNotExists(record)) {
                summary.historyInserted++;
            } else {
                summary.historySkipped++;
            }
            TicketIdGenerator.syncTicketSequence(record.getTicketId());
        }

        slotDAO.syncSlotStatusesFromTickets();
        summary.warnings.addAll(warnings);
        return summary;
    }

    public static final class MigrationSummary {
        private int usersInserted;
        private int vehiclesInserted;
        private int vehiclesSkipped;
        private int ticketsInserted;
        private int ticketsSkipped;
        private int historyInserted;
        private int historySkipped;
        private final ArrayList<String> warnings = new ArrayList<>();

        public int getUsersInserted() {
            return usersInserted;
        }

        public int getVehiclesInserted() {
            return vehiclesInserted;
        }

        public int getVehiclesSkipped() {
            return vehiclesSkipped;
        }

        public int getTicketsInserted() {
            return ticketsInserted;
        }

        public int getTicketsSkipped() {
            return ticketsSkipped;
        }

        public int getHistoryInserted() {
            return historyInserted;
        }

        public int getHistorySkipped() {
            return historySkipped;
        }

        public ArrayList<String> getWarnings() {
            return warnings;
        }

        @Override
        public String toString() {
            return String.format(
                    "MigrationSummary[users=+%d, vehicles=+%d (skipped %d), "
                            + "activeTickets=+%d (skipped %d), history=+%d (skipped %d), warnings=%d]",
                    usersInserted,
                    vehiclesInserted, vehiclesSkipped,
                    ticketsInserted, ticketsSkipped,
                    historyInserted, historySkipped,
                    warnings.size());
        }
    }
}
