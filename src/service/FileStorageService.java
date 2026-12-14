package service;

import exception.DataStorageException;
import exception.InvalidTimeException;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.io.StreamTokenizer;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import manager.ParkingLayout;
import model.ActivityLog;
import model.Bike;
import model.Car;
import model.Customer;
import model.ParkingAttendant;
import model.ParkingHistoryRecord;
import model.ParkingSlot;
import model.ParkingTicket;
import model.Truck;
import model.User;
import model.Vehicle;
import util.ConsoleFormatter;
import util.DateTimeHelper;
import util.InputValidator;
import util.ParkingConstants;
import util.TicketIdGenerator;

/**
 * Handles plain-text CSV persistence, activity log export, StreamTokenizer analysis,
 * and byte-stream (FileInputStream / FileOutputStream) backup & restore operations.
 */
public class FileStorageService {

    private static final String BACKUP_MAGIC_HEADER = "SMARTPARK_BAK_V1";
    private static final DateTimeFormatter BACKUP_TS_FORMAT =
            DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss");

    public boolean hasAnySavedFiles() {
        return new File(ParkingConstants.VEHICLES_FILE).exists()
                || new File(ParkingConstants.ACTIVE_TICKETS_FILE).exists()
                || new File(ParkingConstants.HISTORY_FILE).exists();
    }

    public void saveAll(
            ArrayList<Vehicle> vehicles,
            ArrayList<ParkingTicket> activeTickets,
            ArrayList<ParkingHistoryRecord> history) throws DataStorageException {
        ensureDirectoryExists(ParkingConstants.DATA_DIRECTORY);
        saveVehicles(vehicles);
        saveActiveTickets(activeTickets);
        saveHistory(history);
    }

    /**
     * Exports persistent activity logs from MySQL to data/activity_log.txt using try-with-resources.
     */
    public void exportActivityLogs(ArrayList<ActivityLog> logs) throws DataStorageException {
        ensureDirectoryExists(ParkingConstants.DATA_DIRECTORY);
        try (BufferedWriter writer = new BufferedWriter(new FileWriter(ParkingConstants.ACTIVITY_LOG_FILE))) {
            writer.write("SmartPark Pro - Persistent Activity Log Export");
            writer.newLine();
            writer.write("Exported At: " + DateTimeHelper.format(LocalDateTime.now()));
            writer.newLine();
            writer.write("Timestamp           | Activity Type        | Vehicle      | Description");
            writer.newLine();
            writer.write("------------------------------------------------------------------------------------");
            writer.newLine();
            if (logs != null) {
                for (ActivityLog log : logs) {
                    writer.write(log.toExportLine());
                    writer.newLine();
                }
            }
        } catch (IOException e) {
            throw new DataStorageException("Failed to export activity logs to " + ParkingConstants.ACTIVITY_LOG_FILE, e);
        }
    }

    /**
     * Byte-stream file copy using FileInputStream and FileOutputStream with try-with-resources.
     * Prevents accidental overwriting when allowOverwrite is false.
     */
    public long copyFileWithByteStreams(File source, File destination, boolean allowOverwrite)
            throws DataStorageException {
        if (source == null || !source.exists() || !source.isFile()) {
            throw new DataStorageException("Source file does not exist: " + (source == null ? "null" : source.getPath()));
        }
        if (destination == null) {
            throw new DataStorageException("Destination file cannot be null.");
        }
        if (destination.exists() && !allowOverwrite) {
            throw new DataStorageException(
                    "Refusing to overwrite existing file: " + destination.getPath());
        }
        File parent = destination.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new DataStorageException("Unable to create directory: " + parent.getPath());
        }

        long totalBytes = 0L;
        byte[] buffer = new byte[4096];
        try (FileInputStream fis = new FileInputStream(source);
             FileOutputStream fos = new FileOutputStream(destination)) {
            int bytesRead;
            while ((bytesRead = fis.read(buffer)) != -1) {
                fos.write(buffer, 0, bytesRead);
                totalBytes += bytesRead;
            }
            fos.flush();
        } catch (IOException e) {
            throw new DataStorageException(
                    "Byte-stream copy failed (" + source.getName() + " -> " + destination.getName() + "): "
                            + e.getMessage(), e);
        }
        return totalBytes;
    }

    /**
     * Creates a collision-safe, timestamped binary backup file (.bak) and byte-copied CSV snapshot
     * under data/backups/ without overwriting any existing backup.
     */
    public BackupResult createTimestampedBackup(
            List<User> users,
            List<Vehicle> vehicles,
            List<ParkingTicket> activeTickets,
            List<ParkingHistoryRecord> history,
            List<ActivityLog> activityLogs) throws DataStorageException {
        ensureDirectoryExists(ParkingConstants.DATA_DIRECTORY);
        ensureDirectoryExists(ParkingConstants.BACKUP_DIRECTORY);

        // Keep data/*.txt synchronized first so CSV snapshot copies match DB state
        saveVehicles(new ArrayList<>(vehicles));
        saveActiveTickets(new ArrayList<>(activeTickets));
        saveHistory(new ArrayList<>(history));
        exportActivityLogs(new ArrayList<>(activityLogs));

        String timestamp = LocalDateTime.now().format(BACKUP_TS_FORMAT);
        File backupFile = resolveUniqueFile(
                new File(ParkingConstants.BACKUP_DIRECTORY),
                "smartpark_backup_" + timestamp,
                ".bak");

        String usersCsv = buildUsersCsvText(users);
        String vehiclesCsv = buildVehiclesCsvText(vehicles);
        String ticketsCsv = buildActiveTicketsCsvText(activeTickets);
        String historyCsv = buildHistoryCsvText(history);
        String logsText = buildActivityLogsText(activityLogs);

        try (FileOutputStream fos = new FileOutputStream(backupFile);
             DataOutputStream dos = new DataOutputStream(fos)) {
            dos.writeUTF(BACKUP_MAGIC_HEADER);
            dos.writeUTF(DateTimeHelper.format(LocalDateTime.now()));
            writeByteBlock(dos, usersCsv);
            writeByteBlock(dos, vehiclesCsv);
            writeByteBlock(dos, ticketsCsv);
            writeByteBlock(dos, historyCsv);
            writeByteBlock(dos, logsText);
            dos.flush();
        } catch (IOException e) {
            throw new DataStorageException("Failed to write timestamped byte-stream backup: " + e.getMessage(), e);
        }

        // Also create a timestamped folder of byte-copied CSV/text files
        File snapshotDir = resolveUniqueDirectory(
                new File(ParkingConstants.BACKUP_DIRECTORY),
                "snapshot_" + timestamp);
        if (!snapshotDir.mkdirs()) {
            throw new DataStorageException("Unable to create backup snapshot directory: " + snapshotDir.getPath());
        }
        copyIfExists(ParkingConstants.VEHICLES_FILE, new File(snapshotDir, "vehicles.txt"));
        copyIfExists(ParkingConstants.ACTIVE_TICKETS_FILE, new File(snapshotDir, "active_tickets.txt"));
        copyIfExists(ParkingConstants.HISTORY_FILE, new File(snapshotDir, "parking_history.txt"));
        copyIfExists(ParkingConstants.ACTIVITY_LOG_FILE, new File(snapshotDir, "activity_log.txt"));

        return new BackupResult(
                backupFile.getPath(),
                backupFile.length(),
                snapshotDir.getPath(),
                vehicles.size(),
                activeTickets.size(),
                history.size(),
                activityLogs.size());
    }

    /**
     * Reads and validates a .bak backup file using FileInputStream and DataInputStream.
     */
    public BackupContent readBackupBundle(File backupFile) throws DataStorageException {
        if (backupFile == null || !backupFile.exists() || !backupFile.isFile()) {
            throw new DataStorageException("Backup file not found: "
                    + (backupFile == null ? "null" : backupFile.getPath()));
        }

        try (FileInputStream fis = new FileInputStream(backupFile);
             DataInputStream dis = new DataInputStream(fis)) {
            String header = dis.readUTF();
            if (!BACKUP_MAGIC_HEADER.equals(header)) {
                throw new DataStorageException("Invalid backup format header: " + header);
            }
            String createdAt = dis.readUTF();
            String usersCsv = readByteBlock(dis);
            String vehiclesCsv = readByteBlock(dis);
            String activeTicketsCsv = readByteBlock(dis);
            String historyCsv = readByteBlock(dis);
            String activityLogsText = readByteBlock(dis);

            return new BackupContent(
                    backupFile.getPath(),
                    createdAt,
                    backupFile.length(),
                    usersCsv,
                    vehiclesCsv,
                    activeTicketsCsv,
                    historyCsv,
                    activityLogsText);
        } catch (IOException e) {
            throw new DataStorageException("Failed to read backup file via FileInputStream: " + e.getMessage(), e);
        }
    }

    /**
     * Restores the contents of a .bak file into a target directory using FileOutputStream,
     * refusing to overwrite existing files unless allowOverwrite is true.
     */
    public List<String> restoreBackupFilesToDirectory(
            File backupFile,
            File targetDirectory,
            boolean allowOverwrite) throws DataStorageException {
        BackupContent content = readBackupBundle(backupFile);
        if (targetDirectory == null) {
            throw new DataStorageException("Target restore directory cannot be null.");
        }
        if (!targetDirectory.exists() && !targetDirectory.mkdirs()) {
            throw new DataStorageException("Unable to create restore directory: " + targetDirectory.getPath());
        }

        List<String> writtenFiles = new ArrayList<>();
        writtenFiles.add(writeTextWithByteStream(
                new File(targetDirectory, "users.txt"), content.getUsersCsv(), allowOverwrite));
        writtenFiles.add(writeTextWithByteStream(
                new File(targetDirectory, "vehicles.txt"), content.getVehiclesCsv(), allowOverwrite));
        writtenFiles.add(writeTextWithByteStream(
                new File(targetDirectory, "active_tickets.txt"), content.getActiveTicketsCsv(), allowOverwrite));
        writtenFiles.add(writeTextWithByteStream(
                new File(targetDirectory, "parking_history.txt"), content.getHistoryCsv(), allowOverwrite));
        writtenFiles.add(writeTextWithByteStream(
                new File(targetDirectory, "activity_log.txt"), content.getActivityLogsText(), allowOverwrite));
        return writtenFiles;
    }

    public List<File> listBackupFiles() {
        File dir = new File(ParkingConstants.BACKUP_DIRECTORY);
        if (!dir.exists() || !dir.isDirectory()) {
            return new ArrayList<>();
        }
        File[] files = dir.listFiles((d, name) -> name.endsWith(".bak"));
        if (files == null) {
            return new ArrayList<>();
        }
        List<File> list = new ArrayList<>(Arrays.asList(files));
        list.sort(Comparator.comparing(File::getName).reversed());
        return list;
    }

    /**
     * Parses vehicles from a CSV text block (e.g., from a restored .bak bundle).
     */
    public ArrayList<Vehicle> parseVehiclesFromCsvText(String csvText, ArrayList<String> warnings) {
        ArrayList<Vehicle> list = new ArrayList<>();
        if (csvText == null || csvText.trim().isEmpty()) {
            return list;
        }
        try (BufferedReader reader = new BufferedReader(new StringReader(csvText))) {
            String line;
            int lineNum = 0;
            while ((line = reader.readLine()) != null) {
                lineNum++;
                if (lineNum == 1 && line.startsWith("vehicleNumber,")) {
                    continue;
                }
                if (line.trim().isEmpty()) {
                    continue;
                }
                Vehicle v = parseVehicleLine(line, lineNum, warnings);
                if (v != null) {
                    list.add(v);
                }
            }
        } catch (IOException ignored) {
            // StringReader does not throw I/O failures in normal execution
        }
        return list;
    }

    /**
     * Parses users from a restored CSV text block.
     */
    public ArrayList<User> parseUsersFromCsvText(String csvText) {
        ArrayList<User> list = new ArrayList<>();
        if (csvText == null || csvText.trim().isEmpty()) {
            return list;
        }
        try (BufferedReader reader = new BufferedReader(new StringReader(csvText))) {
            String line;
            int lineNum = 0;
            while ((line = reader.readLine()) != null) {
                lineNum++;
                if (lineNum == 1 && line.startsWith("userId,")) {
                    continue;
                }
                if (line.trim().isEmpty()) {
                    continue;
                }
                String[] parts = line.split(",");
                if (parts.length < 7) {
                    continue;
                }
                String userId = parts[0].trim();
                String name = parts[1].trim();
                String phone = parts[2].trim();
                String userType = parts[3].trim();
                if ("ATTENDANT".equalsIgnoreCase(userType)) {
                    list.add(new ParkingAttendant(userId, name, phone, parts[5].trim(), parts[6].trim()));
                } else {
                    list.add(new Customer(userId, name, phone, parts[4].trim()));
                }
            }
        } catch (IOException ignored) {
            // StringReader safe
        }
        return list;
    }

    /**
     * Parses active tickets from a restored CSV text block.
     */
    public ArrayList<ParkingTicket> parseActiveTicketsFromCsvText(
            String csvText,
            ParkingLayout layout,
            ArrayList<Vehicle> vehicles,
            ArrayList<String> warnings) {
        ArrayList<ParkingTicket> list = new ArrayList<>();
        if (csvText == null || csvText.trim().isEmpty()) {
            return list;
        }
        try (BufferedReader reader = new BufferedReader(new StringReader(csvText))) {
            String line;
            int lineNum = 0;
            while ((line = reader.readLine()) != null) {
                lineNum++;
                if (lineNum == 1 && line.startsWith("ticketId,")) {
                    continue;
                }
                if (line.trim().isEmpty()) {
                    continue;
                }
                ParkingTicket ticket = parseActiveTicketLine(line, lineNum, layout, vehicles, warnings);
                if (ticket != null) {
                    list.add(ticket);
                }
            }
        } catch (IOException ignored) {
            // StringReader safe
        }
        return list;
    }

    /**
     * Parses parking history records from a restored CSV text block.
     */
    public ArrayList<ParkingHistoryRecord> parseHistoryFromCsvText(
            String csvText,
            ArrayList<String> warnings) {
        ArrayList<ParkingHistoryRecord> list = new ArrayList<>();
        if (csvText == null || csvText.trim().isEmpty()) {
            return list;
        }
        try (BufferedReader reader = new BufferedReader(new StringReader(csvText))) {
            String line;
            int lineNum = 0;
            while ((line = reader.readLine()) != null) {
                lineNum++;
                if (lineNum == 1 && line.startsWith("ticketId,")) {
                    continue;
                }
                if (line.trim().isEmpty()) {
                    continue;
                }
                ParkingHistoryRecord record = parseHistoryLine(line, lineNum, warnings);
                if (record != null) {
                    list.add(record);
                }
            }
        } catch (IOException ignored) {
            // StringReader safe
        }
        return list;
    }

    /**
     * Meaningful StreamTokenizer use case:
     * Tokenizes data/parking_history.txt into TT_WORD and TT_NUMBER tokens to summarize
     * vehicle types, billed hours, and total revenue directly from the CSV file.
     */
    public HistoryTokenSummary analyzeHistoryWithStreamTokenizer(String filePath) throws DataStorageException {
        File file = new File(filePath);
        if (!file.exists()) {
            throw new DataStorageException("History CSV file not found: " + filePath);
        }

        int recordCount = 0;
        int bikeCount = 0;
        int carCount = 0;
        int truckCount = 0;
        long totalBilledHours = 0L;
        double totalRevenue = 0.0;

        try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
            StreamTokenizer tokenizer = new StreamTokenizer(reader);
            tokenizer.resetSyntax();
            tokenizer.wordChars('A', 'Z');
            tokenizer.wordChars('a', 'z');
            tokenizer.wordChars('_', '_');
            tokenizer.wordChars('0', '9');
            tokenizer.whitespaceChars(0, ' ');
            tokenizer.whitespaceChars(',', ',');
            tokenizer.ordinaryChar('-');
            tokenizer.ordinaryChar(':');
            tokenizer.parseNumbers();
            tokenizer.eolIsSignificant(true);

            boolean isHeader = true;
            String lineType = null;
            List<Double> lineNumbers = new ArrayList<>();

            int token;
            while ((token = tokenizer.nextToken()) != StreamTokenizer.TT_EOF) {
                if (token == StreamTokenizer.TT_EOL) {
                    if (!isHeader && lineType != null && lineNumbers.size() >= 2) {
                        recordCount++;
                        if (ParkingConstants.VEHICLE_TYPE_BIKE.equals(lineType)) {
                            bikeCount++;
                        } else if (ParkingConstants.VEHICLE_TYPE_CAR.equals(lineType)) {
                            carCount++;
                        } else if (ParkingConstants.VEHICLE_TYPE_TRUCK.equals(lineType)) {
                            truckCount++;
                        }
                        double billedHoursVal = lineNumbers.get(lineNumbers.size() - 2);
                        double feeVal = lineNumbers.get(lineNumbers.size() - 1);
                        totalBilledHours += Math.round(billedHoursVal);
                        totalRevenue += feeVal;
                    }
                    isHeader = false;
                    lineType = null;
                    lineNumbers.clear();
                } else if (token == StreamTokenizer.TT_WORD) {
                    String word = tokenizer.sval.trim().toUpperCase();
                    if (ParkingConstants.VEHICLE_TYPE_BIKE.equals(word)
                            || ParkingConstants.VEHICLE_TYPE_CAR.equals(word)
                            || ParkingConstants.VEHICLE_TYPE_TRUCK.equals(word)) {
                        lineType = word;
                    }
                } else if (token == StreamTokenizer.TT_NUMBER) {
                    lineNumbers.add(tokenizer.nval);
                }
            }

            // Handle final line if file does not end with a newline
            if (!isHeader && lineType != null && lineNumbers.size() >= 2) {
                recordCount++;
                if (ParkingConstants.VEHICLE_TYPE_BIKE.equals(lineType)) {
                    bikeCount++;
                } else if (ParkingConstants.VEHICLE_TYPE_CAR.equals(lineType)) {
                    carCount++;
                } else if (ParkingConstants.VEHICLE_TYPE_TRUCK.equals(lineType)) {
                    truckCount++;
                }
                totalBilledHours += Math.round(lineNumbers.get(lineNumbers.size() - 2));
                totalRevenue += lineNumbers.get(lineNumbers.size() - 1);
            }
        } catch (IOException e) {
            throw new DataStorageException("StreamTokenizer failed while reading " + filePath + ": " + e.getMessage(), e);
        }

        return new HistoryTokenSummary(
                filePath, recordCount, bikeCount, carCount, truckCount, totalBilledHours, totalRevenue);
    }

    private void saveVehicles(ArrayList<Vehicle> vehicles) throws DataStorageException {
        try (BufferedWriter writer = new BufferedWriter(new FileWriter(ParkingConstants.VEHICLES_FILE))) {
            writer.write(buildVehiclesCsvText(vehicles));
        } catch (IOException e) {
            throw new DataStorageException("Failed to save vehicles file.", e);
        }
    }

    private void saveActiveTickets(ArrayList<ParkingTicket> activeTickets) throws DataStorageException {
        try (BufferedWriter writer = new BufferedWriter(new FileWriter(ParkingConstants.ACTIVE_TICKETS_FILE))) {
            writer.write(buildActiveTicketsCsvText(activeTickets));
        } catch (IOException e) {
            throw new DataStorageException("Failed to save active tickets file.", e);
        }
    }

    private void saveHistory(ArrayList<ParkingHistoryRecord> history) throws DataStorageException {
        try (BufferedWriter writer = new BufferedWriter(new FileWriter(ParkingConstants.HISTORY_FILE))) {
            writer.write(buildHistoryCsvText(history));
        } catch (IOException e) {
            throw new DataStorageException("Failed to save parking history file.", e);
        }
    }

    public ArrayList<Vehicle> loadVehicles(ArrayList<String> warnings) throws DataStorageException {
        ArrayList<Vehicle> loaded = new ArrayList<>();
        File file = new File(ParkingConstants.VEHICLES_FILE);
        if (!file.exists()) {
            return loaded;
        }

        try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
            String line;
            int lineNum = 0;
            while ((line = reader.readLine()) != null) {
                lineNum++;
                if (lineNum == 1 && line.startsWith("vehicleNumber,")) {
                    continue;
                }
                if (line.trim().isEmpty()) {
                    continue;
                }
                Vehicle v = parseVehicleLine(line, lineNum, warnings);
                if (v != null) {
                    loaded.add(v);
                }
            }
        } catch (IOException e) {
            throw new DataStorageException("Failed to read vehicles file.", e);
        }
        return loaded;
    }

    public ArrayList<ParkingTicket> loadActiveTickets(
            ParkingLayout layout,
            ArrayList<Vehicle> vehicles,
            ArrayList<String> warnings) throws DataStorageException {
        ArrayList<ParkingTicket> loaded = new ArrayList<>();
        File file = new File(ParkingConstants.ACTIVE_TICKETS_FILE);
        if (!file.exists()) {
            return loaded;
        }

        try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
            String line;
            int lineNum = 0;
            while ((line = reader.readLine()) != null) {
                lineNum++;
                if (lineNum == 1 && line.startsWith("ticketId,")) {
                    continue;
                }
                if (line.trim().isEmpty()) {
                    continue;
                }
                ParkingTicket ticket = parseActiveTicketLine(line, lineNum, layout, vehicles, warnings);
                if (ticket != null) {
                    loaded.add(ticket);
                    TicketIdGenerator.syncTicketSequence(ticket.getTicketId());
                }
            }
        } catch (IOException e) {
            throw new DataStorageException("Failed to read active tickets file.", e);
        }
        return loaded;
    }

    public ArrayList<ParkingHistoryRecord> loadHistory(ArrayList<String> warnings) throws DataStorageException {
        ArrayList<ParkingHistoryRecord> loaded = new ArrayList<>();
        File file = new File(ParkingConstants.HISTORY_FILE);
        if (!file.exists()) {
            return loaded;
        }

        try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
            String line;
            int lineNum = 0;
            while ((line = reader.readLine()) != null) {
                lineNum++;
                if (lineNum == 1 && line.startsWith("ticketId,")) {
                    continue;
                }
                if (line.trim().isEmpty()) {
                    continue;
                }
                ParkingHistoryRecord record = parseHistoryLine(line, lineNum, warnings);
                if (record != null) {
                    loaded.add(record);
                    TicketIdGenerator.syncTicketSequence(record.getTicketId());
                }
            }
        } catch (IOException e) {
            throw new DataStorageException("Failed to read parking history file.", e);
        }
        return loaded;
    }

    private String buildUsersCsvText(List<User> users) {
        StringBuilder sb = new StringBuilder();
        sb.append("userId,name,phone,userType,membershipTier,gateNumber,shiftName").append(System.lineSeparator());
        if (users != null) {
            for (User u : users) {
                if (u instanceof ParkingAttendant att) {
                    sb.append(String.join(",",
                            u.getUserId(),
                            sanitizeField(u.getName()),
                            sanitizeField(u.getPhone()),
                            "ATTENDANT",
                            "",
                            sanitizeField(att.getGateNumber()),
                            sanitizeField(att.getShiftName())));
                } else if (u instanceof Customer cust) {
                    sb.append(String.join(",",
                            u.getUserId(),
                            sanitizeField(u.getName()),
                            sanitizeField(u.getPhone()),
                            "CUSTOMER",
                            sanitizeField(cust.getMembershipTier()),
                            "",
                            ""));
                }
                sb.append(System.lineSeparator());
            }
        }
        return sb.toString();
    }

    private String buildVehiclesCsvText(List<Vehicle> vehicles) {
        StringBuilder sb = new StringBuilder();
        sb.append("vehicleNumber,vehicleType,ownerName,ownerPhone,detail").append(System.lineSeparator());
        if (vehicles != null) {
            for (Vehicle v : vehicles) {
                sb.append(formatVehicleCsv(v)).append(System.lineSeparator());
            }
        }
        return sb.toString();
    }

    private String buildActiveTicketsCsvText(List<ParkingTicket> activeTickets) {
        StringBuilder sb = new StringBuilder();
        sb.append("ticketId,vehicleNumber,slotId,attendantName,entryTime").append(System.lineSeparator());
        if (activeTickets != null) {
            for (ParkingTicket t : activeTickets) {
                if (!t.isActive()) {
                    continue;
                }
                sb.append(String.join(",",
                        t.getTicketId(),
                        t.getVehicle().getVehicleNumber(),
                        t.getSlot().getSlotId(),
                        sanitizeField(t.getAttendantName()),
                        DateTimeHelper.format(t.getEntryTime()))).append(System.lineSeparator());
            }
        }
        return sb.toString();
    }

    private String buildHistoryCsvText(List<ParkingHistoryRecord> history) {
        StringBuilder sb = new StringBuilder();
        sb.append("ticketId,vehicleNumber,vehicleType,slotId,entryTime,exitTime,billedHours,feePaid")
                .append(System.lineSeparator());
        if (history != null) {
            for (ParkingHistoryRecord r : history) {
                sb.append(String.join(",",
                        r.getTicketId(),
                        r.getVehicleNumber(),
                        r.getVehicleType(),
                        r.getSlotId(),
                        DateTimeHelper.format(r.getEntryTime()),
                        DateTimeHelper.format(r.getExitTime()),
                        String.valueOf(r.getBilledHours()),
                        String.format("%.2f", r.getFeePaid()))).append(System.lineSeparator());
            }
        }
        return sb.toString();
    }

    private String buildActivityLogsText(List<ActivityLog> logs) {
        StringBuilder sb = new StringBuilder();
        sb.append("SmartPark Pro - Persistent Activity Log Export").append(System.lineSeparator());
        sb.append("Timestamp           | Activity Type        | Vehicle      | Description")
                .append(System.lineSeparator());
        if (logs != null) {
            for (ActivityLog log : logs) {
                sb.append(log.toExportLine()).append(System.lineSeparator());
            }
        }
        return sb.toString();
    }

    private void writeByteBlock(DataOutputStream dos, String text) throws IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        dos.writeInt(bytes.length);
        dos.write(bytes);
    }

    private String readByteBlock(DataInputStream dis) throws IOException {
        int len = dis.readInt();
        if (len < 0 || len > 50_000_000) {
            throw new IOException("Corrupt backup block length: " + len);
        }
        byte[] bytes = dis.readNBytes(len);
        if (bytes.length != len) {
            throw new IOException("Unexpected end of backup stream.");
        }
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private String writeTextWithByteStream(File target, String content, boolean allowOverwrite)
            throws DataStorageException {
        if (target.exists() && !allowOverwrite) {
            throw new DataStorageException("Refusing to overwrite existing restore target: " + target.getPath());
        }
        try (FileOutputStream fos = new FileOutputStream(target)) {
            fos.write(content.getBytes(StandardCharsets.UTF_8));
            fos.flush();
            return target.getPath();
        } catch (IOException e) {
            throw new DataStorageException("Failed to write restored file " + target.getPath() + ": " + e.getMessage(), e);
        }
    }

    private void copyIfExists(String sourcePath, File destination) throws DataStorageException {
        File source = new File(sourcePath);
        if (source.exists()) {
            copyFileWithByteStreams(source, destination, false);
        }
    }

    private File resolveUniqueFile(File directory, String baseName, String extension) {
        File candidate = new File(directory, baseName + extension);
        int suffix = 1;
        while (candidate.exists()) {
            candidate = new File(directory, baseName + "_" + suffix + extension);
            suffix++;
        }
        return candidate;
    }

    private File resolveUniqueDirectory(File parent, String baseName) {
        File candidate = new File(parent, baseName);
        int suffix = 1;
        while (candidate.exists()) {
            candidate = new File(parent, baseName + "_" + suffix);
            suffix++;
        }
        return candidate;
    }

    private void ensureDirectoryExists(String dirPath) throws DataStorageException {
        File dir = new File(dirPath);
        if (!dir.exists() && !dir.mkdirs()) {
            throw new DataStorageException("Unable to create directory: " + dir.getPath());
        }
    }

    private String formatVehicleCsv(Vehicle v) {
        String detail;
        if (v instanceof Bike) {
            detail = String.valueOf(((Bike) v).hasHelmetStorage());
        } else if (v instanceof Car) {
            detail = sanitizeField(((Car) v).getBodyType());
        } else if (v instanceof Truck) {
            detail = String.format("%.1f", ((Truck) v).getLoadCapacityTons());
        } else {
            detail = "Standard";
        }
        return String.join(",",
                v.getVehicleNumber(),
                v.getVehicleType(),
                sanitizeField(v.getOwnerName()),
                sanitizeField(v.getOwnerPhone()),
                detail);
    }

    private Vehicle parseVehicleLine(String line, int lineNum, ArrayList<String> warnings) {
        String[] parts = line.split(",");
        if (parts.length < 5) {
            warnings.add("vehicles.txt line " + lineNum + ": skipped malformed row.");
            return null;
        }
        String number = InputValidator.normalizeVehicleNumber(parts[0]);
        String type = parts[1].trim().toUpperCase();
        String owner = parts[2].trim();
        String phone = parts[3].trim();
        String detail = parts[4].trim();

        if (!InputValidator.isValidVehicleNumber(number) || !InputValidator.isValidVehicleType(type)) {
            warnings.add("vehicles.txt line " + lineNum + ": invalid vehicle number or type.");
            return null;
        }

        try {
            if (ParkingConstants.VEHICLE_TYPE_BIKE.equals(type)) {
                return new Bike(number, owner, phone, Boolean.parseBoolean(detail));
            }
            if (ParkingConstants.VEHICLE_TYPE_CAR.equals(type)) {
                return new Car(number, owner, phone, detail.isEmpty() ? "Sedan" : detail);
            }
            double tons = Double.parseDouble(detail);
            return new Truck(number, owner, phone, tons > 0 ? tons : 2.0);
        } catch (NumberFormatException e) {
            warnings.add("vehicles.txt line " + lineNum + ": invalid numeric detail, skipped.");
            return null;
        }
    }

    private ParkingTicket parseActiveTicketLine(
            String line,
            int lineNum,
            ParkingLayout layout,
            ArrayList<Vehicle> vehicles,
            ArrayList<String> warnings) {
        String[] parts = line.split(",");
        if (parts.length < 5) {
            warnings.add("active_tickets.txt line " + lineNum + ": skipped malformed row.");
            return null;
        }
        String ticketId = parts[0].trim();
        String vehicleNumber = InputValidator.normalizeVehicleNumber(parts[1]);
        String slotId = parts[2].trim().toUpperCase();
        String attendant = parts[3].trim();

        Vehicle vehicle = findVehicleByNumber(vehicles, vehicleNumber);
        if (vehicle == null) {
            warnings.add("active_tickets.txt line " + lineNum + ": vehicle " + vehicleNumber + " not found.");
            return null;
        }
        ParkingSlot slot = layout.findSlotById(slotId);
        if (slot == null || slot.isOccupied() || !slot.isCompatibleWith(vehicle)) {
            warnings.add("active_tickets.txt line " + lineNum + ": slot " + slotId + " unavailable or incompatible.");
            return null;
        }

        try {
            LocalDateTime entryTime = DateTimeHelper.parse(parts[4]);
            slot.assignVehicle(vehicle.getVehicleNumber());
            return new ParkingTicket(ticketId, vehicle, slot, attendant, entryTime);
        } catch (InvalidTimeException e) {
            warnings.add("active_tickets.txt line " + lineNum + ": " + e.getMessage());
            return null;
        }
    }

    private ParkingHistoryRecord parseHistoryLine(String line, int lineNum, ArrayList<String> warnings) {
        String[] parts = line.split(",");
        if (parts.length < 8) {
            warnings.add("parking_history.txt line " + lineNum + ": skipped malformed row.");
            return null;
        }
        try {
            String ticketId = parts[0].trim();
            String vehicleNumber = InputValidator.normalizeVehicleNumber(parts[1]);
            String vehicleType = parts[2].trim().toUpperCase();
            String slotId = parts[3].trim().toUpperCase();
            LocalDateTime entryTime = DateTimeHelper.parse(parts[4]);
            LocalDateTime exitTime = DateTimeHelper.parse(parts[5]);
            long billedHours = Long.parseLong(parts[6].trim());
            double feePaid = Double.parseDouble(parts[7].trim());
            if (exitTime.isBefore(entryTime) || billedHours <= 0 || feePaid < 0) {
                warnings.add("parking_history.txt line " + lineNum + ": invalid duration or fee, skipped.");
                return null;
            }
            return new ParkingHistoryRecord(
                    ticketId, vehicleNumber, vehicleType, slotId, entryTime, exitTime, billedHours, feePaid);
        } catch (NumberFormatException | InvalidTimeException e) {
            warnings.add("parking_history.txt line " + lineNum + ": " + e.getMessage());
            return null;
        }
    }

    private Vehicle findVehicleByNumber(ArrayList<Vehicle> vehicles, String vehicleNumber) {
        for (int i = 0; i < vehicles.size(); i++) {
            Vehicle v = vehicles.get(i);
            if (v.getVehicleNumber().equals(vehicleNumber)) {
                return v;
            }
        }
        return null;
    }

    private String sanitizeField(String value) {
        if (value == null) {
            return "";
        }
        return value.replace(",", " ").trim();
    }

    public static final class BackupResult {
        private final String backupFilePath;
        private final long backupSizeBytes;
        private final String snapshotDirectoryPath;
        private final int vehicleCount;
        private final int activeTicketCount;
        private final int historyCount;
        private final int activityLogCount;

        public BackupResult(
                String backupFilePath,
                long backupSizeBytes,
                String snapshotDirectoryPath,
                int vehicleCount,
                int activeTicketCount,
                int historyCount,
                int activityLogCount) {
            this.backupFilePath = backupFilePath;
            this.backupSizeBytes = backupSizeBytes;
            this.snapshotDirectoryPath = snapshotDirectoryPath;
            this.vehicleCount = vehicleCount;
            this.activeTicketCount = activeTicketCount;
            this.historyCount = historyCount;
            this.activityLogCount = activityLogCount;
        }

        public String getBackupFilePath() {
            return backupFilePath;
        }

        public long getBackupSizeBytes() {
            return backupSizeBytes;
        }

        public String getSnapshotDirectoryPath() {
            return snapshotDirectoryPath;
        }

        public int getVehicleCount() {
            return vehicleCount;
        }

        public int getActiveTicketCount() {
            return activeTicketCount;
        }

        public int getHistoryCount() {
            return historyCount;
        }

        public int getActivityLogCount() {
            return activityLogCount;
        }
    }

    public static final class BackupContent {
        private final String backupFilePath;
        private final String createdAt;
        private final long byteSize;
        private final String usersCsv;
        private final String vehiclesCsv;
        private final String activeTicketsCsv;
        private final String historyCsv;
        private final String activityLogsText;

        public BackupContent(
                String backupFilePath,
                String createdAt,
                long byteSize,
                String usersCsv,
                String vehiclesCsv,
                String activeTicketsCsv,
                String historyCsv,
                String activityLogsText) {
            this.backupFilePath = backupFilePath;
            this.createdAt = createdAt;
            this.byteSize = byteSize;
            this.usersCsv = usersCsv;
            this.vehiclesCsv = vehiclesCsv;
            this.activeTicketsCsv = activeTicketsCsv;
            this.historyCsv = historyCsv;
            this.activityLogsText = activityLogsText;
        }

        public String getBackupFilePath() {
            return backupFilePath;
        }

        public String getCreatedAt() {
            return createdAt;
        }

        public long getByteSize() {
            return byteSize;
        }

        public String getUsersCsv() {
            return usersCsv;
        }

        public String getVehiclesCsv() {
            return vehiclesCsv;
        }

        public String getActiveTicketsCsv() {
            return activeTicketsCsv;
        }

        public String getHistoryCsv() {
            return historyCsv;
        }

        public String getActivityLogsText() {
            return activityLogsText;
        }
    }

    public static final class HistoryTokenSummary {
        private final String filePath;
        private final int recordCount;
        private final int bikeCount;
        private final int carCount;
        private final int truckCount;
        private final long totalBilledHours;
        private final double totalRevenue;

        public HistoryTokenSummary(
                String filePath,
                int recordCount,
                int bikeCount,
                int carCount,
                int truckCount,
                long totalBilledHours,
                double totalRevenue) {
            this.filePath = filePath;
            this.recordCount = recordCount;
            this.bikeCount = bikeCount;
            this.carCount = carCount;
            this.truckCount = truckCount;
            this.totalBilledHours = totalBilledHours;
            this.totalRevenue = totalRevenue;
        }

        public int getRecordCount() {
            return recordCount;
        }

        public int getBikeCount() {
            return bikeCount;
        }

        public int getCarCount() {
            return carCount;
        }

        public int getTruckCount() {
            return truckCount;
        }

        public long getTotalBilledHours() {
            return totalBilledHours;
        }

        public double getTotalRevenue() {
            return totalRevenue;
        }

        public String formatReport() {
            StringBuilder sb = new StringBuilder();
            sb.append(ConsoleFormatter.subHeader("STREAMTOKENIZER HISTORY SUMMARY")).append('\n');
            sb.append("  File               : ").append(filePath).append('\n');
            sb.append("  Records Tokenized  : ").append(recordCount).append('\n');
            sb.append("  Vehicle Breakdown  : Bikes=").append(bikeCount)
                    .append(", Cars=").append(carCount)
                    .append(", Trucks=").append(truckCount).append('\n');
            sb.append("  Total Billed Hours : ").append(totalBilledHours).append('\n');
            sb.append("  Total Revenue      : ").append(ConsoleFormatter.formatCurrency(totalRevenue)).append('\n');
            sb.append(ConsoleFormatter.divider('-'));
            return sb.toString();
        }
    }
}
