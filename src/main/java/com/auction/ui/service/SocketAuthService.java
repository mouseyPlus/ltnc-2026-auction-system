package com.auction.ui.service;

import com.auction.network.AuctionClient;
import com.auction.network.AuctionMessage;
import com.auction.network.MessageType;
import java.io.IOException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Handles user authentication through the auction server. */
public final class SocketAuthService {

  private SocketAuthService() {}

  /**
   * Authenticates a user through the shared socket connection.
   *
   * @param username the account username
   * @param password the account password
   * @return the {@code AUTH_RESULT} response from the server
   * @throws IOException if communication fails or the response type is unexpected
   * @throws InterruptedException if the waiting thread is interrupted
   * @throws ExecutionException if the connection closes before a response arrives
   * @throws TimeoutException if the server does not respond in time
   */
  public static AuctionMessage login(String username, String password)
      throws IOException, InterruptedException, ExecutionException, TimeoutException {

    AuctionClient client = SocketClientManager.getClient();

    AuctionMessage request = AuctionMessage.authenticate(
        client.nextRequestId(),
        username,
        password);

    AuctionMessage response = client.sendAndAwait(request, 5, TimeUnit.SECONDS);

    if (response.getType() != MessageType.AUTH_RESULT) {
      throw new IOException("Unexpected authentication response.");
    }

    return response;
  }

  /**
   * Registers a new user through the shared socket connection.
   *
   * @param username the account username
   * @param phone the user's phone number
   * @param email the user's email address
   * @param password the account password
   * @return {@code REGISTER_RESULT} or {@code ERROR} response from the server
   * @throws IOException if communication fails or the response type is unexpected
   * @throws InterruptedException if the waiting thread is interrupted
   * @throws ExecutionException if the connection closes before a response arrives
   * @throws TimeoutException if the server does not respond in time
   */
  public static AuctionMessage register(
      String username, String phone, String email, String password)
      throws IOException, InterruptedException, ExecutionException, TimeoutException {

    AuctionClient client = SocketClientManager.getClient();

    AuctionMessage request = AuctionMessage.register(
        client.nextRequestId(),
        username,
        phone,
        email,
        password);

    AuctionMessage response = client.sendAndAwait(request, 5, TimeUnit.SECONDS);

    if (response.getType() != MessageType.REGISTER_RESULT
        && response.getType() != MessageType.ERROR) {
      throw new IOException("Unexpected registration response.");
    }

    return response;
  }
}