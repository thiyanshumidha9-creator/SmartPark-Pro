package database;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import model.ParkingHistoryRecord;

/**
 * JDBC Data Access Object for completed parking history records.
 */
public class ParkingHistoryDAO {

    public void insertHistory(ParkingHistoryRecord record) throws SQLException {
        if (record == null) {
            return;
        }
        String sql = "INSERT INTO parking_history "
                + "(ticket_id, vehicle_number, vehicle_type, slot_number, "
                + "entry_time, exit_time, duration_minutes, billed_hours, total_fee) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)";

        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            bindParameters(ps, record);
            ps.executeUpdate();
        }
    }

    public boolean insertIfNotExists(ParkingHistoryRecord record) throws SQLException {
        if (record == null) {
            return false;
        }
        String sql = "INSERT IGNORE INTO parking_history "
                + "(ticket_id, vehicle_number, vehicle_type, slot_number, "
                + "entry_time, exit_time, duration_minutes, billed_hours, total_fee) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)";

        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            bindParameters(ps, record);
            return ps.executeUpdate() > 0;
        }
    }

    public ArrayList<ParkingHistoryRecord> findAll() throws SQLException {
        ArrayList<ParkingHistoryRecord> records = new ArrayList<>();
        String sql = "SELECT ticket_id, vehicle_number, vehicle_type, slot_number, "
                + "entry_time, exit_time, duration_minutes, billed_hours, total_fee "
                + "FROM parking_history ORDER BY exit_time DESC";

        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                records.add(new ParkingHistoryRecord(
                        rs.getString("ticket_id"),
                        rs.getString("vehicle_number"),
                        rs.getString("vehicle_type"),
                        rs.getString("slot_number"),
                        rs.getTimestamp("entry_time").toLocalDateTime(),
                        rs.getTimestamp("exit_time").toLocalDateTime(),
                        rs.getLong("duration_minutes"),
                        rs.getLong("billed_hours"),
                        rs.getDouble("total_fee")));
            }
        }
        return records;
    }

    public int countTodayExits() throws SQLException {
        String sql = "SELECT COUNT(*) FROM parking_history WHERE DATE(exit_time) = CURDATE()";
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            return rs.next() ? rs.getInt(1) : 0;
        }
    }

    public double getTodayRevenue() throws SQLException {
        String sql = "SELECT COALESCE(SUM(total_fee), 0.0) FROM parking_history WHERE DATE(exit_time) = CURDATE()";
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            return rs.next() ? rs.getDouble(1) : 0.0;
        }
    }

    public double getTotalRevenue() throws SQLException {
        String sql = "SELECT COALESCE(SUM(total_fee), 0.0) FROM parking_history";
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            return rs.next() ? rs.getDouble(1) : 0.0;
        }
    }

    public int count() throws SQLException {
        String sql = "SELECT COUNT(*) FROM parking_history";
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            return rs.next() ? rs.getInt(1) : 0;
        }
    }

    private void bindParameters(PreparedStatement ps, ParkingHistoryRecord record) throws SQLException {
        ps.setString(1, record.getTicketId());
        ps.setString(2, record.getVehicleNumber());
        ps.setString(3, record.getVehicleType());
        ps.setString(4, record.getSlotId());
        ps.setTimestamp(5, Timestamp.valueOf(record.getEntryTime()));
        ps.setTimestamp(6, Timestamp.valueOf(record.getExitTime()));
        ps.setLong(7, record.getDurationMinutes());
        ps.setLong(8, record.getBilledHours());
        ps.setDouble(9, record.getFeePaid());
    }
}
