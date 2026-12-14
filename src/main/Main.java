package main;

import exception.DataStorageException;
import java.util.ArrayList;
import java.util.Scanner;
import manager.ParkingManager;
import service.ParkingReportService;
import thread.AlertProcessorThread;
import thread.AlertQueue;
import thread.MonitorLog;
import thread.ParkingMonitor;
import util.ParkingConstants;

/**
 * Application entry point for SmartPark Pro.
 */
public class Main {

    public static void main(String[] args) {
        ParkingManager parkingManager = new ParkingManager();
        ParkingReportService reportService = new ParkingReportService();
        MonitorLog monitorLog = new MonitorLog();
        AlertQueue alertQueue = new AlertQueue(20);
        ParkingMonitor monitor = new ParkingMonitor(parkingManager, monitorLog, alertQueue);
        AlertProcessorThread alertProcessor = new AlertProcessorThread(alertQueue, parkingManager, monitorLog);
        Scanner scanner = new Scanner(System.in);

        try {
            ArrayList<String> warnings = parkingManager.initializeData();
            if (!warnings.isEmpty()) {
                System.out.println("Data initialization completed with " + warnings.size() + " warning(s):");
                for (int i = 0; i < warnings.size(); i++) {
                    System.out.println("  - " + warnings.get(i));
                }
            }
        } catch (DataStorageException e) {
            System.out.println("Database warning: " + e.getMessage());
            System.out.println("Please verify MySQL is running and config/db.properties is configured.");
        }

        alertProcessor.startProcessor();
        monitor.startMonitor();
        System.out.println(ParkingConstants.APP_NAME + " started. Monitor producer & alert consumer active.");

        try {
            ConsoleUI ui = new ConsoleUI(
                    parkingManager, reportService, monitor, alertProcessor, monitorLog, scanner);
            ui.runMenuLoop();
        } finally {
            monitor.stopMonitor();
            alertProcessor.stopProcessor();
            scanner.close();
            System.out.println("Background monitor and alert processor stopped cleanly. Goodbye!");
        }
    }
}
