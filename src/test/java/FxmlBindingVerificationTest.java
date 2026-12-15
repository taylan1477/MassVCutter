import javafx.fxml.FXML;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Headless verification that every FXML file binds cleanly to its controller's @FXML fields and handler methods.
 */
class FxmlBindingVerificationTest {

    private static final List<String> FXML_RESOURCES = List.of(
            "/io/github/taylan1477/massvideocutter/menu.fxml",
            "/io/github/taylan1477/massvideocutter/login_dialog.fxml",
            "/io/github/taylan1477/massvideocutter/settings.fxml",
            "/io/github/taylan1477/massvideocutter/trimdb_browser.fxml",
            "/io/github/taylan1477/massvideocutter/export_dialog.fxml",
            "/io/github/taylan1477/massvideocutter/profile_hub_dialog.fxml",
            "/io/github/taylan1477/massvideocutter/edit_profile_dialog.fxml"
    );

    @Test
    void allFxmlFilesMatchControllerFieldsAndHandlers() throws Exception {
        for (String resourcePath : FXML_RESOURCES) {
            try (InputStream is = getClass().getResourceAsStream(resourcePath)) {
                assertNotNull(is, "Missing FXML resource: " + resourcePath);

                DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
                factory.setNamespaceAware(true);
                Document doc = factory.newDocumentBuilder().parse(is);
                Element root = doc.getDocumentElement();

                String controllerName = root.getAttributeNS("http://javafx.com/fxml/1", "controller");
                if (controllerName == null || controllerName.isBlank()) {
                    controllerName = root.getAttribute("fx:controller");
                }
                assertFalse(controllerName == null || controllerName.isBlank(),
                        "Missing fx:controller in " + resourcePath);

                Class<?> controllerClass = Class.forName(controllerName);
                assertNotNull(controllerClass.getDeclaredConstructor(),
                        "Controller missing no-arg constructor: " + controllerName);

                Set<String> fxIds = new HashSet<>();
                Set<String> handlerMethods = new HashSet<>();
                collectBindings(doc.getDocumentElement(), fxIds, handlerMethods);

                for (Field field : controllerClass.getDeclaredFields()) {
                    if (field.isAnnotationPresent(FXML.class)) {
                        assertTrue(fxIds.contains(field.getName()),
                                "Controller " + controllerClass.getSimpleName()
                                        + " has @FXML field '" + field.getName()
                                        + "' missing fx:id in " + resourcePath);
                    }
                }

                for (String handler : handlerMethods) {
                    boolean found = false;
                    for (Method m : controllerClass.getDeclaredMethods()) {
                        if (m.getName().equals(handler) && m.getParameterCount() <= 1) {
                            found = true;
                            break;
                        }
                    }
                    assertTrue(found, "FXML handler '#" + handler + "' not found on "
                            + controllerClass.getSimpleName() + " for " + resourcePath);
                }
            }
        }
    }

    private void collectBindings(Element element, Set<String> fxIds, Set<String> handlerMethods) {
        NamedNodeMap attrs = element.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String name = attr.getNodeName();
            String localName = attr.getLocalName() != null ? attr.getLocalName() : name;
            String value = attr.getNodeValue();

            if ("fx:id".equals(name) || ("id".equals(localName) && "http://javafx.com/fxml/1".equals(attr.getNamespaceURI()))) {
                fxIds.add(value);
            } else if (("onAction".equals(localName) || "onMouseClicked".equals(localName))
                    && value != null && value.startsWith("#")) {
                handlerMethods.add(value.substring(1));
            }
        }

        NodeList children = element.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child instanceof Element childEl) {
                collectBindings(childEl, fxIds, handlerMethods);
            }
        }
    }
}
