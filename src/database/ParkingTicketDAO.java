package database;

import exception.TicketNotFoundException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import model.ParkingHistoryRecord;
import model.ParkingSlot;
import model.ParkingTicket;
import model.Vehicle;
import util.ParkingConstants;

/**
 * JDBC Data Access Object for parking_tickets CRUD operations and slot state synchronization.
 */
public class ParkingTicketDAO {

    public void createTicket(ParkingTicket ticket) throws SQLException {
        if (ticket == null) {
            return;
        }
        int vehicleId = resolveVehicleId(ticket.getVehicle());
        String insertTicketSql = "INSERT INTO parking_tickets "
                + "(ticket_id, vehicle_id, slot_id, attendant_name, entry_time, "
                + "parking_status, parking_fee, overstay_alerted) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)";
        String updateSlotSql = "UPDATE parking_slots SET availability_status = ? WHERE slot_id = ?";

        try (Connection conn = DatabaseConnection.getConnection()) {
            boolean previousAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);
            try {
                try (PreparedStatement ps = conn.prepareStatement(insertTicketSql)) {
                    ps.setString(1, ticket.getTicketId());
                    ps.setInt(2, vehicleId);
                    ps.setString(3, ticket.getSlot().getSlotId());
                    ps.setString(4, ticket.getAttendantName());
                    ps.setTimestamp(5, Timestamp.valueOf(ticket.getEntryTime()));
                    ps.setString(6, ticket.getParkingStatus());
                    ps.setDouble(7, ticket.getParkingFee());
                    ps.setBoolean(8, ticket.isOverstayAlerted());
                    ps.executeUpdate();
                }
                try (PreparedStatement psSlot = conn.prepareStatement(updateSlotSql)) {
                    psSlot.setString(1, ParkingConstants.SLOT_STATUS_OCCUPIED);
                    psSlot.setString(2, ticket.getSlot().getSlotId());
                    psSlot.executeUpdate();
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

    /**
     * Inserts a ticket if its ticket_id does not already exist (idempotent migration/seeding).
     */
    public boolean insertIfNotExists(ParkingTicket ticket) throws SQLException {
        if (ticket == null || findByTicketId(ticket.getTicketId()) != null) {
            return false;
        }
        createTicket(ticket);
        return true;
    }

    public ArrayList<ParkingTicket> findActiveTickets() throws SQLException {
        ArrayList<ParkingTicket> tickets = new ArrayList<>();
        String sql = "SELECT t.ticket_id, t.attendant_name, t.entry_time, t.exit_time, "
                + "t.parking_status, t.parking_fee, t.overstay_alerted, "
                + "v.vehicle_id, v.vehicle_number, v.owner_name, v.owner_phone, "
                + "v.vehicle_type, v.vehicle_details, v.registration_date, "
                + "s.slot_id, s.floor_number, s.slot_number, s.slot_type "
                + "FROM parking_tickets t "
                + "INNER JOIN vehicles v ON t.vehicle_id = v.vehicle_id "
                + "INNER JOIN parking_slots s ON t.slot_id = s.slot_id "
                + "WHERE t.parking_status IN (?, ?) "
                + "ORDER BY t.entry_time ASC";

        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, ParkingConstants.TICKET_STATUS_ACTIVE);
            ps.setString(2, ParkingConstants.TICKET_STATUS_OVERSTAY);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    tickets.add(mapJoinedRow(rs));
                }
            }
        }
        return tickets;
    }

    public ParkingTicket findByTicketId(String ticketId) throws SQLException {
        if (ticketId == null || ticketId.trim().isEmpty()) {
            return null;
        }
        String sql = "SELECT t.ticket_id, t.attendant_name, t.entry_time, t.exit_time, "
                + "t.parking_status, t.parking_fee, t.overstay_alerted, "
                + "v.vehicle_id, v.vehicle_number, v.owner_name, v.owner_phone, "
                + "v.vehicle_type, v.vehicle_details, v.registration_date, "
                + "s.slot_id, s.floor_number, s.slot_number, s.slot_type "
                + "FROM parking_tickets t "
                + "INNER JOIN vehicles v ON t.vehicle_id = v.vehicle_id "
                + "INNER JOIN parking_slots s ON t.slot_id = s.slot_id "
                + "WHERE t.ticket_id = ?";

        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, ticketId.trim().toUpperCase());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return mapJoinedRow(rs);
                }
            }
        }
        return null;
    }

    /**
     * Atomically closes the ticket, frees the parking slot, and archives the trip in parking_history.
     */
    public void closeTicketWithHistory(
            String ticketId,
            LocalDateTime exitTime,
            double parkingFee,
            String slotId,
            ParkingHistoryRecord historyRecord) throws SQLException {
        String updateTicketSql = "UPDATE parking_tickets "
                + "SET exit_time = ?, parking_status = ?, parking_fee = ? "
                + "WHERE ticket_id = ?";
        String updateSlotSql = "UPDATE parking_slots SET availability_status = ? WHERE slot_id = ?";
        String insertHistorySql = "INSERT INTO parking_history "
                + "(ticket_id, vehicle_number, vehicle_type, slot_number, "
                + "entry_time, exit_time, duration_minutes, billed_hours, total_fee) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)";

        try (Connection conn = DatabaseConnection.getConnection()) {
            boolean previousAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);
            try {
                try (PreparedStatement psTicket = conn.prepareStatement(updateTicketSql)) {
                    psTicket.setTimestamp(1, Timestamp.valueOf(exitTime));
                    psTicket.setString(2, ParkingConstants.TICKET_STATUS_CLOSED);
                    psTicket.setDouble(3, parkingFee);
                    psTicket.setString(4, ticketId);
                    psTicket.executeUpdate();
                }
                try (PreparedStatement psSlot = conn.prepareStatement(updateSlotSql)) {
                    psSlot.setString(1, ParkingConstants.SLOT_STATUS_AVAILABLE);
                    psSlot.setString(2, slotId);
                    psSlot.executeUpdate();
                }
                try (PreparedStatement psHistory = conn.prepareStatement(insertHistorySql)) {
                    psHistory.setString(1, historyRecord.getTicketId());
                    psHistory.setString(2, historyRecord.getVehicleNumber());
                    psHistory.setString(3, historyRecord.getVehicleType());
                    psHistory.setString(4, historyRecord.getSlotId());
                    psHistory.setTimestamp(5, Timestamp.valueOf(historyRecord.getEntryTime()));
                    psHistory.setTimestamp(6, Timestamp.valueOf(historyRecord.getExitTime()));
                    psHistory.setLong(7, historyRecord.getDurationMinutes());
                    psHistory.setLong(8, historyRecord.getBilledHours());
                    psHistory.setDouble(9, historyRecord.getFeePaid());
                    psHistory.executeUpdate();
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

    public void updateOnExit(String ticketId, LocalDateTime exitTime, double parkingFee, String slotId)
            throws SQLException {
        String updateTicketSql = "UPDATE parking_tickets "
                + "SET exit_time = ?, parking_status = ?, parking_fee = ? "
                + "WHERE ticket_id = ?";
        String updateSlotSql = "UPDATE parking_slots SET availability_status = ? WHERE slot_id = ?";

        try (Connection conn = DatabaseConnection.getConnection()) {
            boolean previousAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);
            try {
                try (PreparedStatement psTicket = conn.prepareStatement(updateTicketSql)) {
                    psTicket.setTimestamp(1, Timestamp.valueOf(exitTime));
                    psTicket.setString(2, ParkingConstants.TICKET_STATUS_CLOSED);
                    psTicket.setDouble(3, parkingFee);
                    psTicket.setString(4, ticketId);
                    psTicket.executeUpdate();
                }
                try (PreparedStatement psSlot = conn.prepareStatement(updateSlotSql)) {
                    psSlot.setString(1, ParkingConstants.SLOT_STATUS_AVAILABLE);
                    psSlot.setString(2, slotId);
                    psSlot.executeUpdate();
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

    public void updateOverstayStatus(String ticketId, String status, boolean overstayAlerted) throws SQLException {
        String sql = "UPDATE parking_tickets SET parking_status = ?, overstay_alerted = ? WHERE ticket_id = ?";
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, status);
            ps.setBoolean(2, overstayAlerted);
            ps.setString(3, ticketId);
            ps.executeUpdate();
        }
    }

    /**
     * Atomically marks an active ticket as OVERSTAY (overstay_alerted = TRUE)
     * and inserts OVERSTAY_DETECTED + OVERSTAY_ALERT rows into activity_logs.
     * Prevents duplicate alerts for the same ticket using overstay_alerted = FALSE guard.
     *
     * @return true if this call newly triggered the overstay transition and alerts; false if already alerted.
     */
    public boolean markTicketOverstayWithLogs(
            String ticketId,
            String vehicleNumber,
            String detectDescription,
            String alertDescription,
            LocalDateTime eventTime) throws SQLException {
        String updateSql = "UPDATE parking_tickets "
                + "SET parking_status = ?, overstay_alerted = TRUE "
                + "WHERE ticket_id = ? AND parking_status IN (?, ?) AND overstay_alerted = FALSE";
        String insertLogSql = "INSERT INTO activity_logs "
                + "(activity_type, vehicle_number, description, activity_timestamp) "
                + "VALUES (?, ?, ?, ?)";

        try (Connection conn = DatabaseConnection.getConnection()) {
            boolean previousAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);
            try {
                int updated;
                try (PreparedStatement psUpdate = conn.prepareStatement(updateSql)) {
                    psUpdate.setString(1, ParkingConstants.TICKET_STATUS_OVERSTAY);
                    psUpdate.setString(2, ticketId);
                    psUpdate.setString(3, ParkingConstants.TICKET_STATUS_ACTIVE);
                    psUpdate.setString(4, ParkingConstants.TICKET_STATUS_OVERSTAY);
                    updated = psUpdate.executeUpdate();
                }

                if (updated > 0) {
                    Timestamp ts = Timestamp.valueOf(eventTime != null ? eventTime : LocalDateTime.now());
                    try (PreparedStatement psLog = conn.prepareStatement(insertLogSql)) {
                        psLog.setString(1, "OVERSTAY_DETECTED");
                        psLog.setString(2, vehicleNumber);
                        psLog.setString(3, detectDescription);
                        psLog.setTimestamp(4, ts);
                        psLog.addBatch();

                        psLog.setString(1, "OVERSTAY_ALERT");
                        psLog.setString(2, vehicleNumber);
                        psLog.setString(3, alertDescription);
                        psLog.setTimestamp(4, ts);
                        psLog.addBatch();

                        psLog.executeBatch();
                    }
                }
                conn.commit();
                return updated > 0;
            } catch (SQLException e) {
                conn.rollback();
                throw e;
            } finally {
                conn.setAutoCommit(previousAutoCommit);
            }
        }
    }

    public int countOverstayActiveTickets() throws SQLException {
        String sql = "SELECT COUNT(*) FROM parking_tickets WHERE parking_status = ?";
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, ParkingConstants.TICKET_STATUS_OVERSTAY);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    /**
     * Deletes a ticket record only if it is already CLOSED; completed parking_history is preserved.
     */
    public boolean deleteClosedTicket(String ticketId) throws SQLException, TicketNotFoundException {
        ParkingTicket existing = findByTicketId(ticketId);
        if (existing == null) {
            throw new TicketNotFoundException("Ticket " + ticketId + " not found.");
        }
        if (existing.isActive()) {
            throw new TicketNotFoundException(
                    "Cannot delete active/overstay ticket " + ticketId + ". Process vehicle exit first.");
        }
        String sql = "DELETE FROM parking_tickets WHERE ticket_id = ? AND parking_status = ?";
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, existing.getTicketId());
            ps.setString(2, ParkingConstants.TICKET_STATUS_CLOSED);
            return ps.executeUpdate() > 0;
        }
    }

    public int countTodayEntries() throws SQLException {
        String sql = "SELECT COUNT(*) FROM parking_tickets WHERE DATE(entry_time) = CURDATE()";
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            return rs.next() ? rs.getInt(1) : 0;
        }
    }

    public int countAll() throws SQLException {
        String sql = "SELECT COUNT(*) FROM parking_tickets";
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            return rs.next() ? rs.getInt(1) : 0;
        }
    }

    private int resolveVehicleId(Vehicle vehicle) throws SQLException {
        if (vehicle.getVehicleId() > 0) {
            return vehicle.getVehicleId();
        }
        VehicleDAO vehicleDAO = new VehicleDAO();
        Vehicle found = vehicleDAO.findByVehicleNumber(vehicle.getVehicleNumber());
        if (found != null) {
            vehicle.setVehicleId(found.getVehicleId());
            return found.getVehicleId();
        }
        throw new SQLException("Vehicle " + vehicle.getVehicleNumber() + " must be registered in MySQL before ticketing.");
    }

    private ParkingTicket mapJoinedRow(ResultSet rs) throws SQLException {
        Vehicle vehicle = VehicleDAO.mapRow(rs);
        ParkingSlot slot = new ParkingSlot(
                rs.getString("slot_id"),
                rs.getInt("floor_number"),
                rs.getInt("slot_number"),
                rs.getString("slot_type"));

        String status = rs.getString("parking_status");
        if (!ParkingConstants.TICKET_STATUS_CLOSED.equalsIgnoreCase(status)) {
            slot.assignVehicle(vehicle.getVehicleNumber());
        }

        Timestamp entryTs = rs.getTimestamp("entry_time");
        Timestamp exitTs = rs.getTimestamp("exit_time");
        ParkingTicket ticket = new ParkingTicket(
                rs.getString("ticket_id"),
                vehicle,
                slot,
                rs.getString("attendant_name"),
                entryTs != null ? entryTs.toLocalDateTime() : LocalDateTime.now());

        ticket.setParkingFee(rs.getDouble("parking_fee"));
        ticket.setOverstayAlerted(rs.getBoolean("overstay_alerted"));
        if (ParkingConstants.TICKET_STATUS_CLOSED.equalsIgnoreCase(status) && exitTs != null) {
            ticket.markExited(exitTs.toLocalDateTime(), rs.getDouble("parking_fee"));
        } else {
            ticket.setParkingStatus(status);
        }
        return ticket;
    }
}
