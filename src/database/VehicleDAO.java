package database;

import exception.InvalidVehicleException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import model.Bike;
import model.Car;
import model.Truck;
import model.Vehicle;
import util.InputValidator;
import util.ParkingConstants;

/**
 * JDBC Data Access Object for CRUD operations on registered vehicles.
 */
public class VehicleDAO {

    public Vehicle create(Vehicle vehicle) throws SQLException, InvalidVehicleException {
        if (vehicle == null) {
            throw new InvalidVehicleException("Vehicle cannot be null.");
        }
        String normalizedNumber = InputValidator.normalizeVehicleNumber(vehicle.getVehicleNumber());
        if (findByVehicleNumber(normalizedNumber) != null) {
            throw new InvalidVehicleException("Vehicle " + normalizedNumber + " is already registered.");
        }

        String sql = "INSERT INTO vehicles "
                + "(vehicle_number, owner_name, owner_phone, vehicle_type, vehicle_details, registration_date) "
                + "VALUES (?, ?, ?, ?, ?, ?)";

        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            LocalDateTime regDate = vehicle.getRegistrationDate() != null
                    ? vehicle.getRegistrationDate()
                    : LocalDateTime.now();

            ps.setString(1, normalizedNumber);
            ps.setString(2, vehicle.getOwnerName());
            ps.setString(3, vehicle.getOwnerPhone());
            ps.setString(4, vehicle.getVehicleType());
            ps.setString(5, extractDetails(vehicle));
            ps.setTimestamp(6, Timestamp.valueOf(regDate));
            ps.executeUpdate();

            try (ResultSet keys = ps.getGeneratedKeys()) {
                if (keys.next()) {
                    vehicle.setVehicleId(keys.getInt(1));
                }
            }
            vehicle.setRegistrationDate(regDate);
        }
        return vehicle;
    }

    /**
     * Inserts a vehicle if not already registered. Always populates vehicleId on the passed object.
     *
     * @return true if a new row was inserted, false if the vehicle already existed.
     */
    public boolean insertIfNotExists(Vehicle vehicle) throws SQLException {
        if (vehicle == null) {
            return false;
        }
        String normalizedNumber = InputValidator.normalizeVehicleNumber(vehicle.getVehicleNumber());
        Vehicle existing = findByVehicleNumber(normalizedNumber);
        if (existing != null) {
            vehicle.setVehicleId(existing.getVehicleId());
            vehicle.setRegistrationDate(existing.getRegistrationDate());
            return false;
        }

        String sql = "INSERT IGNORE INTO vehicles "
                + "(vehicle_number, owner_name, owner_phone, vehicle_type, vehicle_details, registration_date) "
                + "VALUES (?, ?, ?, ?, ?, ?)";

        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            LocalDateTime regDate = vehicle.getRegistrationDate() != null
                    ? vehicle.getRegistrationDate()
                    : LocalDateTime.now();

            ps.setString(1, normalizedNumber);
            ps.setString(2, vehicle.getOwnerName());
            ps.setString(3, vehicle.getOwnerPhone());
            ps.setString(4, vehicle.getVehicleType());
            ps.setString(5, extractDetails(vehicle));
            ps.setTimestamp(6, Timestamp.valueOf(regDate));
            int inserted = ps.executeUpdate();

            if (inserted > 0) {
                try (ResultSet keys = ps.getGeneratedKeys()) {
                    if (keys.next()) {
                        vehicle.setVehicleId(keys.getInt(1));
                    }
                }
                return true;
            }
        }
        Vehicle reloaded = findByVehicleNumber(normalizedNumber);
        if (reloaded != null) {
            vehicle.setVehicleId(reloaded.getVehicleId());
        }
        return false;
    }

    public Vehicle findByVehicleNumber(String vehicleNumber) throws SQLException {
        if (vehicleNumber == null || vehicleNumber.trim().isEmpty()) {
            return null;
        }
        String normalized = InputValidator.normalizeVehicleNumber(vehicleNumber);
        String sql = "SELECT vehicle_id, vehicle_number, owner_name, owner_phone, "
                + "vehicle_type, vehicle_details, registration_date "
                + "FROM vehicles WHERE vehicle_number = ?";

        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, normalized);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return mapRow(rs);
                }
            }
        }
        return null;
    }

    public Vehicle findById(int vehicleId) throws SQLException {
        String sql = "SELECT vehicle_id, vehicle_number, owner_name, owner_phone, "
                + "vehicle_type, vehicle_details, registration_date "
                + "FROM vehicles WHERE vehicle_id = ?";

        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, vehicleId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return mapRow(rs);
                }
            }
        }
        return null;
    }

    public ArrayList<Vehicle> findAll() throws SQLException {
        ArrayList<Vehicle> list = new ArrayList<>();
        String sql = "SELECT vehicle_id, vehicle_number, owner_name, owner_phone, "
                + "vehicle_type, vehicle_details, registration_date "
                + "FROM vehicles ORDER BY vehicle_id";

        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                list.add(mapRow(rs));
            }
        }
        return list;
    }

    public boolean update(Vehicle vehicle) throws SQLException {
        if (vehicle == null) {
            return false;
        }
        String normalized = InputValidator.normalizeVehicleNumber(vehicle.getVehicleNumber());
        String sql = "UPDATE vehicles SET owner_name = ?, owner_phone = ?, vehicle_details = ? "
                + "WHERE vehicle_number = ?";

        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, vehicle.getOwnerName());
            ps.setString(2, vehicle.getOwnerPhone());
            ps.setString(3, extractDetails(vehicle));
            ps.setString(4, normalized);
            return ps.executeUpdate() > 0;
        }
    }

    public boolean hasActiveTicket(String vehicleNumber) throws SQLException {
        String normalized = InputValidator.normalizeVehicleNumber(vehicleNumber);
        String sql = "SELECT COUNT(*) FROM parking_tickets t "
                + "INNER JOIN vehicles v ON t.vehicle_id = v.vehicle_id "
                + "WHERE v.vehicle_number = ? AND t.parking_status IN (?, ?)";

        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, normalized);
            ps.setString(2, ParkingConstants.TICKET_STATUS_ACTIVE);
            ps.setString(3, ParkingConstants.TICKET_STATUS_OVERSTAY);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() && rs.getInt(1) > 0;
            }
        }
    }

    /**
     * Deletes a vehicle only if it is not currently parked.
     * Closed ticket references are removed while preserving completed parking_history records.
     */
    public boolean deleteByVehicleNumber(String vehicleNumber) throws SQLException, InvalidVehicleException {
        String normalized = InputValidator.normalizeVehicleNumber(vehicleNumber);
        Vehicle existing = findByVehicleNumber(normalized);
        if (existing == null) {
            return false;
        }
        if (hasActiveTicket(normalized)) {
            throw new InvalidVehicleException(
                    "Cannot delete vehicle " + normalized + " while it has an active or overstay parking ticket.");
        }

        String deleteClosedTicketsSql = "DELETE FROM parking_tickets WHERE vehicle_id = ? AND parking_status = ?";
        String deleteVehicleSql = "DELETE FROM vehicles WHERE vehicle_id = ?";

        try (Connection conn = DatabaseConnection.getConnection()) {
            boolean previousAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);
            try {
                try (PreparedStatement psTickets = conn.prepareStatement(deleteClosedTicketsSql)) {
                    psTickets.setInt(1, existing.getVehicleId());
                    psTickets.setString(2, ParkingConstants.TICKET_STATUS_CLOSED);
                    psTickets.executeUpdate();
                }
                int rows;
                try (PreparedStatement psVehicle = conn.prepareStatement(deleteVehicleSql)) {
                    psVehicle.setInt(1, existing.getVehicleId());
                    rows = psVehicle.executeUpdate();
                }
                conn.commit();
                return rows > 0;
            } catch (SQLException e) {
                conn.rollback();
                throw e;
            } finally {
                conn.setAutoCommit(previousAutoCommit);
            }
        }
    }

    public int count() throws SQLException {
        String sql = "SELECT COUNT(*) FROM vehicles";
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            return rs.next() ? rs.getInt(1) : 0;
        }
    }

    public static String extractDetails(Vehicle vehicle) {
        if (vehicle instanceof Bike bike) {
            return String.valueOf(bike.hasHelmetStorage());
        }
        if (vehicle instanceof Car car) {
            return car.getBodyType();
        }
        if (vehicle instanceof Truck truck) {
            return String.format("%.1f", truck.getLoadCapacityTons());
        }
        return "Standard";
    }

    public static Vehicle mapRow(ResultSet rs) throws SQLException {
        int id = rs.getInt("vehicle_id");
        String number = rs.getString("vehicle_number");
        String ownerName = rs.getString("owner_name");
        String ownerPhone = rs.getString("owner_phone");
        String type = rs.getString("vehicle_type");
        String details = rs.getString("vehicle_details");
        Timestamp regTs = rs.getTimestamp("registration_date");

        Vehicle vehicle;
        if (ParkingConstants.VEHICLE_TYPE_BIKE.equalsIgnoreCase(type)) {
            boolean helmet = details != null && Boolean.parseBoolean(details.trim());
            vehicle = new Bike(number, ownerName, ownerPhone, helmet);
        } else if (ParkingConstants.VEHICLE_TYPE_CAR.equalsIgnoreCase(type)) {
            String body = (details == null || details.trim().isEmpty()) ? "Sedan" : details.trim();
            vehicle = new Car(number, ownerName, ownerPhone, body);
        } else {
            double tons = 2.0;
            if (details != null && !details.trim().isEmpty()) {
                try {
                    tons = Double.parseDouble(details.trim());
                } catch (NumberFormatException ignored) {
                    tons = 2.0;
                }
            }
            vehicle = new Truck(number, ownerName, ownerPhone, tons);
        }

        vehicle.setVehicleId(id);
        if (regTs != null) {
            vehicle.setRegistrationDate(regTs.toLocalDateTime());
        }
        return vehicle;
    }
}
