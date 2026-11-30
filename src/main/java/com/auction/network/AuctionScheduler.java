void main() {
    System.out.println("Phần này của thằng backend");
}

//package com.auction.network;
//
//import java.util.concurrent.Executors;
//import java.util.concurrent.ScheduledExecutorService;
//import java.util.concurrent.TimeUnit;
//
//public class AuctionScheduler {
//    private final AuctionService service;
//    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
//            Thread t = new Thread(r, "auction-scheduler");
//            t.setDaemon(true);
//            return t;
//        });
//
//    public AuctionScheduler(AuctionService service) { this.service = service; }
//
//    public void start(long intervalSeconds) {
//        scheduler.scheduleAtFixedRate(() -> {
//            try {
//                service.closeExpiredAuctions();
//            } catch (Exception e) {
//                System.err.println("[SCHEDULER]: Error while closing expired Auctions." + e.getMessage());
//            }
//        }, 0, intervalSeconds, TimeUnit.SECONDS);
//    }
//
//    public void stop() { scheduler.shutdownNow(); }
//}