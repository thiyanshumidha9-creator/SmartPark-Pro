package database;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import model.ActivityLog;

/**
 * JDBC Data Access Object for persistent operational activity logs.
 */
public class ActivityLogDAO {

    public void insert(ActivityLog log) throws SQLException {
        if (log == null) {
            return;
        }
        String sql = "INSERT INTO activity_logs "
                + "(activity_type, vehicle_number, description, activity_timestamp) "
                + "VALUES (?, ?, ?, ?)";

        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, log.getActivityType());
            if (log.getVehicleNumber() == null || log.getVehicleNumber().trim().isEmpty()) {
                ps.setNull(2, java.sql.Types.VARCHAR);
            } else {
                ps.setString(2, log.getVehicleNumber().trim());
            }
            ps.setString(3, log.getDescription());
            LocalDateTime ts = log.getActivityTimestamp() != null ? log.getActivityTimestamp() : LocalDateTime.now();
            ps.setTimestamp(4, Timestamp.valueOf(ts));
            ps.executeUpdate();
        }
    }

    public ArrayList<ActivityLog> findAll() throws SQLException {
        ArrayList<ActivityLog> logs = new ArrayList<>();
        String sql = "SELECT log_id, activity_type, vehicle_number, description, activity_timestamp "
                + "FROM activity_logs ORDER BY activity_timestamp DESC, log_id DESC";

        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                logs.add(mapRow(rs));
            }
        }
        return logs;
    }

    public ArrayList<ActivityLog> findRecent(int limit) throws SQLException {
        ArrayList<ActivityLog> logs = new ArrayList<>();
        String sql = "SELECT log_id, activity_type, vehicle_number, description, activity_timestamp "
                + "FROM activity_logs ORDER BY activity_timestamp DESC, log_id DESC LIMIT ?";

        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, Math.max(1, limit));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    logs.add(mapRow(rs));
                }
            }
        }
        return logs;
    }

    private ActivityLog mapRow(ResultSet rs) throws SQLException {
        Timestamp ts = rs.getTimestamp("activity_timestamp");
        return new ActivityLog(
                rs.getInt("log_id"),
                rs.getString("activity_type"),
                rs.getString("vehicle_number"),
                rs.getString("description"),
                ts != null ? ts.toLocalDateTime() : LocalDateTime.now());
    }
}
