package database;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import model.ParkingSlot;
import util.ParkingConstants;

/**
 * JDBC Data Access Object for parking slots stored in the parking_slots table.
 */
public class ParkingSlotDAO {

    public ArrayList<ParkingSlot> findAll() throws SQLException {
        ArrayList<ParkingSlot> slots = new ArrayList<>();
        String sql = "SELECT slot_id, floor_number, slot_number, slot_type, availability_status "
                + "FROM parking_slots ORDER BY floor_number, slot_number";

        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                slots.add(mapRow(rs));
            }
        }
        return slots;
    }

    public ParkingSlot findById(String slotId) throws SQLException {
        String sql = "SELECT slot_id, floor_number, slot_number, slot_type, availability_status "
                + "FROM parking_slots WHERE slot_id = ?";
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, slotId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return mapRow(rs);
                }
            }
        }
        return null;
    }

    public void updateAvailability(String slotId, String availabilityStatus) throws SQLException {
        String sql = "UPDATE parking_slots SET availability_status = ? WHERE slot_id = ?";
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, availabilityStatus);
            ps.setString(2, slotId);
            ps.executeUpdate();
        }
    }

    /**
     * Reconciles slot availability against active/overstay tickets on startup.
     */
    public void syncSlotStatusesFromTickets() throws SQLException {
        String resetSql = "UPDATE parking_slots SET availability_status = ?";
        String occupySql = "UPDATE parking_slots s "
                + "INNER JOIN parking_tickets t ON s.slot_id = t.slot_id "
                + "SET s.availability_status = ? "
                + "WHERE t.parking_status IN (?, ?)";

        try (Connection conn = DatabaseConnection.getConnection()) {
            boolean previousAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);
            try {
                try (PreparedStatement psReset = conn.prepareStatement(resetSql)) {
                    psReset.setString(1, ParkingConstants.SLOT_STATUS_AVAILABLE);
                    psReset.executeUpdate();
                }
                try (PreparedStatement psOccupy = conn.prepareStatement(occupySql)) {
                    psOccupy.setString(1, ParkingConstants.SLOT_STATUS_OCCUPIED);
                    psOccupy.setString(2, ParkingConstants.TICKET_STATUS_ACTIVE);
                    psOccupy.setString(3, ParkingConstants.TICKET_STATUS_OVERSTAY);
                    psOccupy.executeUpdate();
                }
                conn.commit();
            } catch (SQLException e) {
                conn.rollback();
                throw e;
            } finally {
                conn.setAutoCommit(previousAutoCommit);
            }
        }
    }

    public int count() throws SQLException {
        String sql = "SELECT COUNT(*) FROM parking_slots";
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            return rs.next() ? rs.getInt(1) : 0;
        }
    }

    private ParkingSlot mapRow(ResultSet rs) throws SQLException {
        ParkingSlot slot = new ParkingSlot(
                rs.getString("slot_id"),
                rs.getInt("floor_number"),
                rs.getInt("slot_number"),
                rs.getString("slot_type"));
        if (ParkingConstants.SLOT_STATUS_OCCUPIED.equalsIgnoreCase(rs.getString("availability_status"))) {
            slot.assignVehicle("OCCUPIED");
        }
        return slot;
    }
}
