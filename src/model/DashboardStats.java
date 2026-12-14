package model;

/**
 * Aggregated real-time dashboard metrics backed by MySQL queries.
 */
public class DashboardStats {

    private final int totalRegisteredVehicles;
    private final int currentlyParkedVehicles;
    private final int totalUsers;
    private final int overstayCount;
    private final int todayEntries;
    private final int todayExits;
    private final double todayRevenue;
    private final int totalCompletedTrips;
    private final double totalHistoricalRevenue;

    public DashboardStats(
            int totalRegisteredVehicles,
            int currentlyParkedVehicles,
            int totalUsers,
            int overstayCount,
            int todayEntries,
            int todayExits,
            double todayRevenue,
            int totalCompletedTrips,
            double totalHistoricalRevenue) {
        this.totalRegisteredVehicles = totalRegisteredVehicles;
        this.currentlyParkedVehicles = currentlyParkedVehicles;
        this.totalUsers = totalUsers;
        this.overstayCount = overstayCount;
        this.todayEntries = todayEntries;
        this.todayExits = todayExits;
        this.todayRevenue = todayRevenue;
        this.totalCompletedTrips = totalCompletedTrips;
        this.totalHistoricalRevenue = totalHistoricalRevenue;
    }

    public int getTotalRegisteredVehicles() {
        return totalRegisteredVehicles;
    }

    public int getCurrentlyParkedVehicles() {
        return currentlyParkedVehicles;
    }

    public int getTotalUsers() {
        return totalUsers;
    }

    public int getOverstayCount() {
        return overstayCount;
    }

    public int getTodayEntries() {
        return todayEntries;
    }

    public int getTodayExits() {
        return todayExits;
    }

    public double getTodayRevenue() {
        return todayRevenue;
    }

    public int getTotalCompletedTrips() {
        return totalCompletedTrips;
    }

    public double getTotalHistoricalRevenue() {
        return totalHistoricalRevenue;
    }
}
