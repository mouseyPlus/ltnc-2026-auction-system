package com.auction.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.auction.ui.model.AuctionSession;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

class SessionHomeCardControllerTest {

  @Test
  void cardCodeComesFromSessionIdNotItemOrSessionName() {
    AuctionSession session = session(
        7L, "Lotus Painting", "ART", "Hanoi", "9:00 AM - 5:00 PM",
        15, 2, "OPEN");

    assertEquals("ONLINE AUCTION AF-007", SessionHomeCardController.formatSessionCode(session));
  }

  @Test
  void cardDateRangeComesFromSessionSchedule() {
    assertEquals(
        "17 Nov 2026 – 1 Dec 2026",
        SessionHomeCardController.formatDateRange(
            Instant.parse("2026-11-17T10:00:00Z"),
            Instant.parse("2026-12-01T10:00:00Z"),
            ZoneOffset.UTC));
  }

  @Test
  void cardTitleUsesSessionNameAndOtherFieldsUseSessionValues() {
    AuctionSession session = session(
        3L,
        "Heritage Jewelry Evening",
        "JEWELRY",
        "Da Nang",
        "10:00 AM - 4:00 PM",
        10,
        5,
        "CLOSED");

    assertEquals("Heritage Jewelry Evening", session.name());
    assertEquals("Jewelry", SessionHomeCardController.formatCategory(session.category()));
    assertEquals("5 / 10 lots", SessionHomeCardController.formatLotCount(session));
    assertEquals("CLOSED", SessionHomeCardController.formatStatus(session));
    assertEquals("DA NANG", SessionHomeCardController.formatLocation(session.location()));
    assertEquals("10:00 AM - 4:00 PM", SessionHomeCardController.formatViewingTime(
        session.viewingTime()));
    assertEquals(
        "/com/auction/image/auctions/jewel1.jpg",
        SessionHomeCardController.imagePathForCategory(session.category()));
  }

  @Test
  void missingSessionLocationAndViewingTimeUseClearPlaceholder() {
    AuctionSession session = session(
        4L, "Unconfigured Details", "ART", null, "  ", 15, 0, "OPEN");

    assertEquals("TBA", SessionHomeCardController.MISSING_VALUE_PLACEHOLDER);
    assertEquals("TBA", SessionHomeCardController.formatLocation(session.location()));
    assertEquals("TBA", SessionHomeCardController.formatViewingTime(session.viewingTime()));
    assertEquals("TBA", SessionHomeCardController.formatCategory(null));
    AuctionSession noStatus = new AuctionSession(
        5L,
        "No Status",
        "Description",
        null,
        null,
        "ART",
        Instant.parse("2026-11-17T00:00:00Z"),
        Instant.parse("2026-12-01T00:00:00Z"),
        Instant.parse("2026-11-01T00:00:00Z"),
        15,
        0,
        null);
    assertEquals("", SessionHomeCardController.formatStatus(noStatus));
    assertEquals("0 / 15 lots", SessionHomeCardController.formatLotCount(session));
  }

  @Test
  void categoryImageMappingMatchesExistingSessionImages() {
    assertEquals(
        "/com/auction/image/auctions/art1.jpg",
        SessionHomeCardController.imagePathForCategory("ART"));
    assertEquals(
        "/com/auction/image/auctions/jewel1.jpg",
        SessionHomeCardController.imagePathForCategory("JEWELRY"));
    assertEquals(
        "/com/auction/image/auctions/vehicle1.jpg",
        SessionHomeCardController.imagePathForCategory("VEHICLE"));
    assertEquals(
        "/com/auction/image/auctions/art1.jpg",
        SessionHomeCardController.imagePathForCategory(null));
  }

  @Test
  void sessionCardFxmlIsReadOnlyAndHasNoSellerToggleBehavior()
      throws IOException, ParserConfigurationException, SAXException {
    Document document = parseFxml("/com/auction/fxml/session-card.fxml");
    Element root = document.getDocumentElement();

    assertEquals("VBox", root.getTagName());
    assertEquals("sessionCard", root.getAttribute("fx:id"));
    assertEquals("com.auction.controller.SessionHomeCardController",
        root.getAttribute("fx:controller"));

    for (String id : List.of(
        "sessionCard",
        "sessionImageView",
        "statusLabel",
        "sessionCodeLabel",
        "sessionDateLabel",
        "sessionTitleLabel",
        "categoryLabel",
        "lotCountLabel",
        "locationLabel",
        "viewingTimesLabel",
        "browseButton",
        "favoriteButton")) {
      assertNotNull(findById(document, id), "Missing fx:id " + id);
    }

    assertTrue(elementsByTagName(document, "RadioButton").isEmpty());
    assertTrue(elementsByTagName(document, "ToggleButton").isEmpty());
    assertFalse(fxmlText("/com/auction/fxml/session-card.fxml").contains("ToggleGroup"));

    Element browseButton = findById(document, "browseButton");
    assertEquals("Button", browseButton.getTagName());
    assertEquals("true", browseButton.getAttribute("disable"));
    assertEquals("BROWSE", browseButton.getAttribute("text"));
    assertFalse(browseButton.hasAttribute("onAction"));

    Element favoriteButton = findById(document, "favoriteButton");
    assertEquals("Button", favoriteButton.getTagName());
    assertEquals("true", favoriteButton.getAttribute("disable"));
    assertFalse(favoriteButton.hasAttribute("onAction"));
  }

  @Test
  void homeCardControllerExposesBrowseCallbackWithoutSellerToggleApi() throws Exception {
    Method setSession = SessionHomeCardController.class.getDeclaredMethod(
        "setSession", AuctionSession.class);
    assertEquals(void.class, setSession.getReturnType());

    Method setOnBrowse = SessionHomeCardController.class.getDeclaredMethod(
        "setOnBrowse", java.util.function.Consumer.class);
    assertEquals(void.class, setOnBrowse.getReturnType());
    assertEquals(java.util.function.Consumer.class, setOnBrowse.getParameterTypes()[0]);

    for (Field field : SessionHomeCardController.class.getDeclaredFields()) {
      String typeName = field.getType().getName();
      assertFalse(typeName.endsWith("ToggleGroup"), "Unexpected ToggleGroup field");
      assertFalse(typeName.endsWith("RadioButton"), "Unexpected RadioButton field");
    }

    assertEquals(
        "Session browsing is not available yet.",
        SessionHomeCardController.BROWSE_UNAVAILABLE_MESSAGE);
    assertEquals(
        "Session favorites are not available yet.",
        SessionHomeCardController.FAVORITE_UNAVAILABLE_MESSAGE);
  }

  @Test
  void sellerSessionCardRemainsUnchangedAndSeparate()
      throws IOException, ParserConfigurationException, SAXException,
      NoSuchMethodException {
    Document document = parseFxml("/com/auction/fxml/auction-session-card.fxml");
    Element root = document.getDocumentElement();

    assertEquals("com.auction.controller.AuctionSessionCardController",
        root.getAttribute("fx:controller"));
    List<Element> radioButtons = elementsByTagName(document, "RadioButton");
    assertEquals(1, radioButtons.size());
    assertEquals("sessionRadioButton", radioButtons.getFirst().getAttribute("fx:id"));

    Method sellerSetSession = AuctionSessionCardController.class.getDeclaredMethod(
        "setSession", AuctionSession.class, javafx.scene.control.ToggleGroup.class);
    assertEquals(void.class, sellerSetSession.getReturnType());

    AuctionSession fullSession = session(
        8L, "Full Session", "ART", "Hanoi", null, 15, 15, "OPEN");
    assertTrue(fullSession.isFull());
    assertFalse(fullSession.isSelectable());
    assertEquals(0, fullSession.availableLots());
    assertEquals(1.0, fullSession.capacityProgress());

    AuctionSession expiredSession = new AuctionSession(
        9L,
        "Closed Submission",
        "Description",
        "Hanoi",
        null,
        "ART",
        Instant.now().plusSeconds(86_400),
        Instant.now().plusSeconds(172_800),
        Instant.now().minusSeconds(60),
        15,
        0,
        "OPEN");
    assertFalse(expiredSession.isSubmissionOpen());
    assertFalse(expiredSession.isSelectable());

    AuctionSession openSession = new AuctionSession(
        10L,
        "Open Submission",
        "Description",
        "Hanoi",
        null,
        "ART",
        Instant.now().plusSeconds(86_400),
        Instant.now().plusSeconds(172_800),
        Instant.now().plusSeconds(3_600),
        15,
        3,
        "OPEN");
    assertTrue(openSession.isSubmissionOpen());
    assertTrue(openSession.isSelectable());
    assertEquals(12, openSession.availableLots());
    assertEquals(0.2, openSession.capacityProgress(), 0.0001);
  }

  @Test
  void homeFxmlPreservesExistingLayoutAndFilterStructure()
      throws IOException, ParserConfigurationException, SAXException {
    Document document = parseFxml("/com/auction/fxml/home.fxml");

    assertEquals("com.auction.controller.HomeController",
        document.getDocumentElement().getAttribute("fx:controller"));

    for (String id : List.of(
        "mainScrollPane",
        "pageContent",
        "heroSection",
        "bannerStackPane",
        "bannerImageView",
        "bannerGradient",
        "bannerSecondImageView",
        "bannerSecondGradient",
        "bannerTextBox",
        "bannerTitleLabel",
        "bannerDescriptionLabel",
        "bannerPreviousButton",
        "bannerNextButton",
        "bannerDot1",
        "bannerDot2",
        "bannerDot3",
        "filterBar",
        "statusMenuButton",
        "locationMenuButton",
        "categoryMenuButton",
        "auctionContent",
        "monthSidebar",
        "auctionGrid")) {
      assertNotNull(findById(document, id), "Missing home.fxml fx:id " + id);
    }

    // Nút tài khoản đã chuyển vào header dùng chung (header.fxml), home.fxml
    // nhúng header qua fx:include thay vì khai báo trực tiếp.
    String homeText = fxmlText("/com/auction/fxml/home.fxml");
    assertFalse(homeText.contains("accountButton"));
    assertTrue(homeText.contains("fx:include") && homeText.contains("header.fxml"));

    Document headerDocument = parseFxml("/com/auction/fxml/header.fxml");
    assertNotNull(
        findById(headerDocument, "accountButton"),
        "Missing header.fxml fx:id accountButton");

    assertFalse(fxmlText("/com/auction/fxml/home.fxml").contains("auction-card.fxml"));
  }

  private static AuctionSession session(
      long id,
      String name,
      String category,
      String location,
      String viewingTime,
      int maxLots,
      int currentLots,
      String status) {
    return new AuctionSession(
        id,
        name,
        "Description",
        location,
        viewingTime,
        category,
        Instant.parse("2026-11-17T00:00:00Z"),
        Instant.parse("2026-12-01T00:00:00Z"),
        Instant.parse("2026-11-01T00:00:00Z"),
        maxLots,
        currentLots,
        status);
  }

  private static Document parseFxml(String resource)
      throws IOException, ParserConfigurationException, SAXException {
    try (InputStream input = resourceStream(resource)) {
      return DocumentBuilderFactory.newInstance()
          .newDocumentBuilder()
          .parse(input);
    }
  }

  private static String fxmlText(String resource) throws IOException {
    try (InputStream input = resourceStream(resource)) {
      return new String(input.readAllBytes(), StandardCharsets.UTF_8);
    }
  }

  private static InputStream resourceStream(String resource) {
    InputStream input = SessionHomeCardControllerTest.class.getResourceAsStream(resource);
    assertNotNull(input, "Missing resource " + resource);
    return input;
  }

  private static Element findById(Document document, String id) {
    NodeList nodes = document.getElementsByTagName("*");
    for (int index = 0; index < nodes.getLength(); index++) {
      Element element = (Element) nodes.item(index);
      if (id.equals(element.getAttribute("fx:id"))) {
        return element;
      }
    }
    return null;
  }

  private static List<Element> elementsByTagName(Document document, String tagName) {
    NodeList nodes = document.getElementsByTagName(tagName);
    List<Element> elements = new ArrayList<>(nodes.getLength());
    for (int index = 0; index < nodes.getLength(); index++) {
      elements.add((Element) nodes.item(index));
    }
    return elements;
  }
}
