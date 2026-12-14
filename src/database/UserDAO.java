package database;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import model.Customer;
import model.ParkingAttendant;
import model.User;

/**
 * JDBC Data Access Object for users (customers and parking attendants).
 */
public class UserDAO {

    private static final String USER_TYPE_ATTENDANT = "ATTENDANT";
    private static final String USER_TYPE_CUSTOMER = "CUSTOMER";

    public boolean insertIfNotExists(User user) throws SQLException {
        if (user == null) {
            return false;
        }
        String sql = "INSERT IGNORE INTO users "
                + "(user_id, name, phone, user_type, membership_type, gate_number, shift) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?)";

        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            bindUserParameters(ps, user);
            return ps.executeUpdate() > 0;
        }
    }

    public void saveOrUpdate(User user) throws SQLException {
        if (user == null) {
            return;
        }
        String sql = "INSERT INTO users "
                + "(user_id, name, phone, user_type, membership_type, gate_number, shift) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?) "
                + "ON DUPLICATE KEY UPDATE "
                + "name = VALUES(name), phone = VALUES(phone), user_type = VALUES(user_type), "
                + "membership_type = VALUES(membership_type), gate_number = VALUES(gate_number), shift = VALUES(shift)";

        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            bindUserParameters(ps, user);
            ps.executeUpdate();
        }
    }

    public User findById(String userId) throws SQLException {
        String sql = "SELECT user_id, name, phone, user_type, membership_type, gate_number, shift "
                + "FROM users WHERE user_id = ?";
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return mapRow(rs);
                }
            }
        }
        return null;
    }

    public ArrayList<User> findAll() throws SQLException {
        ArrayList<User> users = new ArrayList<>();
        String sql = "SELECT user_id, name, phone, user_type, membership_type, gate_number, shift "
                + "FROM users ORDER BY user_id";
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                users.add(mapRow(rs));
            }
        }
        return users;
    }

    public int count() throws SQLException {
        String sql = "SELECT COUNT(*) FROM users";
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            return rs.next() ? rs.getInt(1) : 0;
        }
    }

    private void bindUserParameters(PreparedStatement ps, User user) throws SQLException {
        ps.setString(1, user.getUserId());
        ps.setString(2, user.getName());
        ps.setString(3, user.getPhone());
        if (user instanceof ParkingAttendant attendant) {
            ps.setString(4, USER_TYPE_ATTENDANT);
            ps.setNull(5, java.sql.Types.VARCHAR);
            ps.setString(6, attendant.getGateNumber());
            ps.setString(7, attendant.getShiftName());
        } else if (user instanceof Customer customer) {
            ps.setString(4, USER_TYPE_CUSTOMER);
            ps.setString(5, customer.getMembershipTier());
            ps.setNull(6, java.sql.Types.VARCHAR);
            ps.setNull(7, java.sql.Types.VARCHAR);
        } else {
            ps.setString(4, USER_TYPE_CUSTOMER);
            ps.setString(5, "Regular");
            ps.setNull(6, java.sql.Types.VARCHAR);
            ps.setNull(7, java.sql.Types.VARCHAR);
        }
    }

    private User mapRow(ResultSet rs) throws SQLException {
        String userId = rs.getString("user_id");
        String name = rs.getString("name");
        String phone = rs.getString("phone");
        String userType = rs.getString("user_type");

        if (USER_TYPE_ATTENDANT.equalsIgnoreCase(userType)) {
            String gate = rs.getString("gate_number");
            String shift = rs.getString("shift");
            return new ParkingAttendant(
                    userId,
                    name,
                    phone,
                    gate != null ? gate : "G1",
                    shift != null ? shift : "Day");
        }
        String membership = rs.getString("membership_type");
        return new Customer(userId, name, phone, membership != null ? membership : "Regular");
    }
}
