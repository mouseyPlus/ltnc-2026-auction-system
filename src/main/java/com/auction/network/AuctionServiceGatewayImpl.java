package com.auction.network;
import com.auction.enums.AuctionStatus;
import com.auction.enums.Role;
import com.auction.exceptions.AuthenticationException;
import com.auction.exceptions.InvalidBidException;
import com.auction.model.User;
import com.auction.service.AuctionService;
import com.auction.model.Auction;
import com.auction.model.Bid;
import com.auction.database.BidDAO;
import com.auction.service.AuthenticationService;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

public class AuctionServiceGatewayImpl implements AuctionServiceGateway {

    private final AuctionService auctionService;
    private final Map<Long, List<AuctionEventListener>> listenersByAuction = new ConcurrentHashMap<>();
    private final BidDAO bidDAO;
    private final AuthenticationService authenticationService;
    public AuctionServiceGatewayImpl(
            AuctionService auctionService,BidDAO bidDAO, AuthenticationService authenticationService) {

        this.auctionService =
                auctionService;
        this.bidDAO = bidDAO;
        this.authenticationService = authenticationService;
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
                auction.getEndTimeUtc().toString(), auction.getBids().size(), highestBidderId
        );
    }

    @Override
    public AuthResult authenticate(
            String username,
            String password)
            throws ServiceException {

        try {
            User user = authenticationService.authenticate(username, password);
            String role = user.getRoles().stream().findFirst().map(Role::name).orElse("BIDDER");

            return AuthResult.success(user.getId(), role, user.getDisplayName());

        } catch (AuthenticationException e) {
            return AuthResult.failure(
                    "AUTH_FAILED",
                    e.getMessage());
        } catch (Exception e) {
            throw new ServiceException("INTERNAL_ERROR", e.getMessage());
        }
    }

    @Override
    public BidResult placeBid(
            long auctionId,
            long bidderId,
            long amount
            )
            throws ServiceException
    {
        Auction auction = auctionService.findAuction(auctionId);
        if (auction == null) {
            throw new ServiceException("AUCTION_NOT_FOUND", "Auction not found");
        }
        try {
            Bid bid = new Bid(null, auctionId, bidderId, amount, Instant.now());
            boolean accepted = auctionService.placeBid(auction, bid);
            Long bidId = bidDAO.createBid(bid);
            auctionService.recordPersistedBid(
                    auction,
                    bid);
            auctionService.publishBidAccepted(
                    auction,
                    bid);
            return BidResult.accepted(auctionId, bid.getBidId() == null ? 0L : bid.getBidId(), amount, auctionService.getCurrentPrice(auction));
        } catch (InvalidBidException e) {
            return BidResult.rejected(
                    auctionId,
                    amount,
                    auctionService.getCurrentPrice(auction),
                    "INVALID_BID"
            );
        } catch (SQLException e) {
            throw new ServiceException("DB_ERROR", "Lỗi cơ sở dữ liệu khi lưu lượt đặt giá: " + e.getMessage());
        }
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