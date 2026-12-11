package com.auction.network;
import com.auction.enums.AuctionStatus;
import com.auction.service.AuctionService;
import com.auction.model.Auction;
import com.auction.model.Bid;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

public class AuctionServiceGatewayImpl implements AuctionServiceGateway {

    private final AuctionService auctionService;
    private final Map<Long, List<AuctionEventListener>> listenersByAuction = new ConcurrentHashMap<>();
    public AuctionServiceGatewayImpl(
            AuctionService auctionService) {

        this.auctionService =
                auctionService;
    }

    @Override
    public AuctionSnapshot getAuction(
            long auctionId)
            throws ServiceException {
        try {
            Auction auction =
                    auctionService.findAuction(
                            auctionId
                    );
            return toSnapshot(auction
            );

        } catch (Exception e) {
            throw new ServiceException(
                    "AUCTION_NOT_FOUND",
                    e.getMessage()
            );
        }
    }

    private AuctionSnapshot toSnapshot(
            Auction auction) {
        Bid highestBid =
                auctionService.getHighestBid(auction);
        long currentHighestBid = highestBid == null
                ? auction.getStartingPrice()
                : highestBid.getAmount();
        Long highestBidderId =
                highestBid == null
                        ? null
                        : highestBid.getBidderId();
        return new AuctionSnapshot(auction.getId(), auction.getItemId(), auction.getSellerId(), auction.getStartingPrice(), currentHighestBid,
                auction.getStatus().name(),
                auction.getStartTimeUtc().toString(),
                auction.getEndTimeUtc().toString(),auction.getBids().size(), highestBidderId
        );
    }
    @Override
    public AuthResult authenticate(
            String username,
            String password)
            throws ServiceException {

        throw new UnsupportedOperationException(
                "Authentication module not implemented yet"
        );
    }
    @Override
    public BidResult placeBid(
            long auctionId,
            long bidderId,
            long amount)
            throws ServiceException {
        Auction auction = auctionService.findAuction(auctionId);
        Bid bid = new Bid(null, auctionId, bidderId, amount, Instant.now());
        boolean accepted = auctionService.placeBid(auction, bid);
        return BidResult.accepted(auctionId, bid.getBidId() == null ? 0L : bid.getBidId(), amount, auctionService.getCurrentPrice(auction));

    }
    public void addEventListener(
            long auctionId,
            AuctionEventListener listener) {
        listenersByAuction.computeIfAbsent(auctionId, id -> new CopyOnWriteArrayList<>()).add(listener);
    }
    public void removeEventListener(
            long auctionId,
            AuctionEventListener listener) {
        List<AuctionEventListener> listeners =
                listenersByAuction.get(auctionId);
        if (listeners != null) {listeners.remove(listener);
        }
    }
    @Override
    public AuctionSnapshot createAuction(
            long sellerId,
            long itemId,
            long startingPrice,
            String startTimeUtc,
            String endTimeUtc)
            throws ServiceException {
        Instant startTime = Instant.parse(startTimeUtc);
        Instant endTime = Instant.parse(endTimeUtc);
        Auction auction =
                new Auction(
                        null,
                        itemId,
                        sellerId,
                        startingPrice,
                        startTime,
                        endTime,
                        AuctionStatus.OPEN
                );
        auctionService.createAuction(auction);
        return toSnapshot(auction);
    }
}