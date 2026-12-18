package com.auction.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

class SellReviewControllerTest {

  private static final String VALID_NAME = "Independent Seller";
  private static final String VALID_EMAIL = "seller@example.com";
  private static final String VALID_COUNTRY_CODE = "+84";
  private static final String VALID_PHONE = "901234567";

  @Test
  void fxmlContainsNoOwnershipToggleAndKeepsContactFieldsEditable()
      throws IOException, ParserConfigurationException, SAXException {
    String fxml = fxmlText();
    Document document = parseFxml();

    assertFalse(fxml.contains("reviewNotOwnerCheckBox"));
    assertFalse(fxml.contains("Tôi không phải chủ sở hữu"));
    assertNull(findById(document, "reviewNotOwnerCheckBox"));

    assertEditableTextField(findById(document, "reviewFullNameField"));
    assertEditableTextField(findById(document, "reviewEmailField"));
    assertEditableTextField(findById(document, "reviewPhoneField"));

    Element countryCode = findById(document, "reviewCountryCodeComboBox");
    assertNotNull(countryCode);
    assertEquals("ComboBox", countryCode.getTagName());
    assertFalse("true".equals(countryCode.getAttribute("disable")));

    List<Element> checkBoxes = elementsByTagName(document, "CheckBox");
    assertEquals(1, checkBoxes.size());
    Element confirmation = checkBoxes.getFirst();
    assertEquals("reviewConfirmationCheckBox", confirmation.getAttribute("fx:id"));
    assertEquals(
        "I confirm that the information provided is accurate and that I have the right to sell "
            + "this item.",
        confirmation.getAttribute("text"));
  }

  @Test
  void validationAcceptsConfirmedContactWithoutOwnershipOrProfileState() {
    assertNull(SellReviewController.validateContactAndConfirmation(
        VALID_NAME, VALID_EMAIL, VALID_COUNTRY_CODE, VALID_PHONE, true));
  }

  @Test
  void validationStillRequiresConfirmationCheckbox() {
    assertEquals(
        "Please confirm your submission.",
        SellReviewController.validateContactAndConfirmation(
            VALID_NAME, VALID_EMAIL, VALID_COUNTRY_CODE, VALID_PHONE, false));
  }

  @Test
  void validationStillChecksContactFields() {
    assertEquals(
        "Please enter your full name.",
        SellReviewController.validateContactAndConfirmation(
            " ", VALID_EMAIL, VALID_COUNTRY_CODE, VALID_PHONE, true));
    assertEquals(
        "Please enter a valid email address.",
        SellReviewController.validateContactAndConfirmation(
            VALID_NAME, "invalid-email", VALID_COUNTRY_CODE, VALID_PHONE, true));
    assertEquals(
        "Please select your country code.",
        SellReviewController.validateContactAndConfirmation(
            VALID_NAME, VALID_EMAIL, null, VALID_PHONE, true));
    assertEquals(
        "Please enter a valid phone number for the selected country code.",
        SellReviewController.validateContactAndConfirmation(
            VALID_NAME, VALID_EMAIL, VALID_COUNTRY_CODE, "123", true));
  }

  @Test
  void ownershipToggleApiIsRemoved() {
    assertThrows(
        NoSuchMethodException.class,
        () -> SellReviewController.class.getDeclaredMethod("isNotOwnerSelected"));
    assertThrows(
        NoSuchMethodException.class,
        () -> SellReviewController.class.getDeclaredMethod(
            "setContactFieldsEditable", boolean.class));
    assertThrows(
        NoSuchFieldException.class,
        () -> SellReviewController.class.getDeclaredField("reviewNotOwnerCheckBox"));
  }

  private static void assertEditableTextField(Element element) {
    assertNotNull(element);
    assertEquals("TextField", element.getTagName());
    assertFalse("false".equals(element.getAttribute("editable")));
    assertFalse("true".equals(element.getAttribute("disable")));
  }

  private static Document parseFxml()
      throws IOException, ParserConfigurationException, SAXException {
    try (InputStream input = fxmlStream()) {
      return DocumentBuilderFactory.newInstance()
          .newDocumentBuilder()
          .parse(input);
    }
  }

  private static String fxmlText() throws IOException {
    try (InputStream input = fxmlStream()) {
      return new String(input.readAllBytes(), StandardCharsets.UTF_8);
    }
  }

  private static InputStream fxmlStream() {
    InputStream input = SellReviewController.class.getResourceAsStream(
        "/com/auction/fxml/sell-review.fxml");
    assertNotNull(input);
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
