package net.fabricmc.filament.task.unpick.generation.lwjgl;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;

import org.jspecify.annotations.Nullable;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

final class Xml {
	private Xml() {
	}

	static Element parse(File file) throws IOException {
		try {
			DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
			factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
			factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
			Document document = factory.newDocumentBuilder().parse(file);
			return document.getDocumentElement();
		} catch (ParserConfigurationException | SAXException e) {
			throw new IOException("Failed to parse " + file, e);
		}
	}

	/// Returns the direct child elements with the tag name.
	static List<Element> children(Element parent, String tagName) {
		List<Element> result = new ArrayList<>();

		for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
			if (node instanceof Element element && element.getTagName().equals(tagName)) {
				result.add(element);
			}
		}

		return result;
	}

	/// Returns all descendant elements with the tag name.
	static List<Element> descendants(Element parent, String tagName) {
		NodeList nodes = parent.getElementsByTagName(tagName);
		List<Element> result = new ArrayList<>(nodes.getLength());

		for (int i = 0; i < nodes.getLength(); i++) {
			result.add((Element) nodes.item(i));
		}

		return result;
	}

	/// Returns the attribute, or null if it is absent or empty.
	static @Nullable String attribute(Element element, String name) {
		String value = element.getAttribute(name);
		return value.isEmpty() ? null : value;
	}

	/// Returns the text of the first direct child element with the tag name, or null if there is none.
	static @Nullable String childText(Element parent, String tagName) {
		List<Element> elements = children(parent, tagName);
		return elements.isEmpty() ? null : elements.getFirst().getTextContent();
	}
}
