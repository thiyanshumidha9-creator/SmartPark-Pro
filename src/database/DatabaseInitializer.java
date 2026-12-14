package database;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import util.ParkingConstants;

/**
 * Initializes the smartpark_pro MySQL database, relational tables, and 5x10 parking slots.
 * Safe to run repeatedly: uses IF NOT EXISTS and INSERT IGNORE to prevent duplicate records.
 */
public final class DatabaseInitializer {

    private DatabaseInitializer() {
    }

    /**
     * Ensures the smartpark_pro database, tables, and 50 parking slots exist.
     */
    public static void initializeDatabase() throws SQLException {
        String dbName = DatabaseConnection.getDatabaseName();
        try (Connection serverConn = DatabaseConnection.getServerConnection();
             Statement stmt = serverConn.createStatement()) {
            stmt.executeUpdate(
                    "CREATE DATABASE IF NOT EXISTS " + dbName
                            + " CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci");
        }

        try (Connection conn = DatabaseConnection.getConnection()) {
            createTables(conn);
            seedParkingSlots(conn);
        }
    }

    private static void createTables(Connection conn) throws SQLException {
        String createUsers = """
                CREATE TABLE IF NOT EXISTS users (
                    user_id VARCHAR(20) PRIMARY KEY,
                    name VARCHAR(100) NOT NULL,
                    phone VARCHAR(20) NOT NULL,
                    user_type VARCHAR(20) NOT NULL,
                    membership_type VARCHAR(40),
                    gate_number VARCHAR(20),
                    shift VARCHAR(30)
                ) ENGINE=InnoDB
                """;

        String createVehicles = """
                CREATE TABLE IF NOT EXISTS vehicles (
                    vehicle_id INT AUTO_INCREMENT PRIMARY KEY,
                    vehicle_number VARCHAR(20) NOT NULL UNIQUE,
                    owner_name VARCHAR(100) NOT NULL,
                    owner_phone VARCHAR(20) NOT NULL,
                    vehicle_type VARCHAR(20) NOT NULL,
                    vehicle_details VARCHAR(100),
                    registration_date DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
                ) ENGINE=InnoDB
                """;

        String createSlots = """
                CREATE TABLE IF NOT EXISTS parking_slots (
                    slot_id VARCHAR(15) PRIMARY KEY,
                    floor_number INT NOT NULL,
                    slot_number INT NOT NULL,
                    slot_type VARCHAR(20) NOT NULL,
                    availability_status VARCHAR(20) NOT NULL DEFAULT 'AVAILABLE',
                    CONSTRAINT uq_floor_slot UNIQUE (floor_number, slot_number)
                ) ENGINE=InnoDB
                """;

        String createTickets = """
                CREATE TABLE IF NOT EXISTS parking_tickets (
                    ticket_id VARCHAR(20) PRIMARY KEY,
                    vehicle_id INT NOT NULL,
                    slot_id VARCHAR(15) NOT NULL,
                    attendant_name VARCHAR(100) NOT NULL,
                    entry_time DATETIME NOT NULL,
                    exit_time DATETIME NULL,
                    parking_status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
                    parking_fee DECIMAL(10, 2) NOT NULL DEFAULT 0.00,
                    overstay_alerted BOOLEAN NOT NULL DEFAULT FALSE,
                    CONSTRAINT fk_tickets_vehicle FOREIGN KEY (vehicle_id)
                        REFERENCES vehicles(vehicle_id) ON DELETE RESTRICT ON UPDATE CASCADE,
                    CONSTRAINT fk_tickets_slot FOREIGN KEY (slot_id)
                        REFERENCES parking_slots(slot_id) ON DELETE RESTRICT ON UPDATE CASCADE
                ) ENGINE=InnoDB
                """;

        String createHistory = """
                CREATE TABLE IF NOT EXISTS parking_history (
                    history_id INT AUTO_INCREMENT PRIMARY KEY,
                    ticket_id VARCHAR(20) NOT NULL UNIQUE,
                    vehicle_number VARCHAR(20) NOT NULL,
                    vehicle_type VARCHAR(20) NOT NULL,
                    slot_number VARCHAR(15) NOT NULL,
                    entry_time DATETIME NOT NULL,
                    exit_time DATETIME NOT NULL,
                    duration_minutes BIGINT NOT NULL,
                    billed_hours BIGINT NOT NULL DEFAULT 1,
                    total_fee DECIMAL(10, 2) NOT NULL
                ) ENGINE=InnoDB
                """;

        String createActivityLogs = """
                CREATE TABLE IF NOT EXISTS activity_logs (
                    log_id INT AUTO_INCREMENT PRIMARY KEY,
                    activity_type VARCHAR(40) NOT NULL,
                    vehicle_number VARCHAR(20),
                    description VARCHAR(255) NOT NULL,
                    activity_timestamp DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
                ) ENGINE=InnoDB
                """;

        try (Statement stmt = conn.createStatement()) {
            stmt.executeUpdate(createUsers);
            stmt.executeUpdate(createVehicles);
            stmt.executeUpdate(createSlots);
            stmt.executeUpdate(createTickets);
            stmt.executeUpdate(createHistory);
            stmt.executeUpdate(createActivityLogs);
        }
    }

    /**
     * Inserts the 5 floors x 10 slots = 50 slots idempotently using INSERT IGNORE.
     * Existing slot availability statuses are preserved across restarts.
     */
    private static void seedParkingSlots(Connection conn) throws SQLException {
        String sql = "INSERT IGNORE INTO parking_slots "
                + "(slot_id, floor_number, slot_number, slot_type, availability_status) "
                + "VALUES (?, ?, ?, ?, ?)";

        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (int floor = 1; floor <= ParkingConstants.TOTAL_FLOORS; floor++) {
                for (int slotNum = 1; slotNum <= ParkingConstants.SLOTS_PER_FLOOR; slotNum++) {
                    String slotType = determineSlotType(slotNum);
                    String prefix = getTypePrefix(slotType);
                    String slotId = String.format("F%d-%s%02d", floor, prefix, slotNum);

                    ps.setString(1, slotId);
                    ps.setInt(2, floor);
                    ps.setInt(3, slotNum);
                    ps.setString(4, slotType);
                    ps.setString(5, ParkingConstants.SLOT_STATUS_AVAILABLE);
                    ps.addBatch();
                }
            }
            ps.executeBatch();
        }
    }

    private static String determineSlotType(int slotNumber) {
        if (slotNumber <= 3) {
            return ParkingConstants.SLOT_TYPE_BIKE;
        }
        if (slotNumber <= 7) {
            return ParkingConstants.SLOT_TYPE_CAR;
        }
        if (slotNumber <= 9) {
            return ParkingConstants.SLOT_TYPE_TRUCK;
        }
        return ParkingConstants.SLOT_TYPE_GENERAL;
    }

    private static String getTypePrefix(String slotType) {
        if (ParkingConstants.SLOT_TYPE_BIKE.equals(slotType)) {
            return "B";
        }
        if (ParkingConstants.SLOT_TYPE_CAR.equals(slotType)) {
            return "C";
        }
        if (ParkingConstants.SLOT_TYPE_TRUCK.equals(slotType)) {
            return "T";
        }
        return "G";
    }
}
