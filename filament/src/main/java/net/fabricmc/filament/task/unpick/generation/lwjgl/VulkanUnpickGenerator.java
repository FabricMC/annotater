package net.fabricmc.filament.task.unpick.generation.lwjgl;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import daomephsta.unpick.constantmappers.datadriven.tree.DataType;
import daomephsta.unpick.constantmappers.datadriven.tree.GroupDefinition;
import daomephsta.unpick.constantmappers.datadriven.tree.TargetMethod;
import org.jspecify.annotations.Nullable;
import org.w3c.dom.Element;

import net.fabricmc.filament.task.unpick.generation.ConstantField;
import net.fabricmc.filament.task.unpick.generation.GeneratedDefinitions;
import net.fabricmc.filament.task.unpick.generation.lwjgl.LwjglBindings.NativeMethod;

/// LWJGL annotates parameters with the Vulkan type, such as `VkFormat` or `VkImageUsageFlags`, which is resolved to the
/// registry's enum, such as `VkFormat` or `VkImageUsageFlagBits`.
public final class VulkanUnpickGenerator {
	public static final String PACKAGE = "org/lwjgl/vulkan";

	private static final Pattern CORE_CLASS = Pattern.compile("VK(\\d+)");
	private static final Pattern HEADER_VERSION = Pattern.compile("VK_HEADER_VERSION\\s+(\\d+)");

	private final LwjglBindings bindings;
	/// Type name to the name of the enum holding its values, after resolving aliases and bitmask types.
	private final Map<String, String> typeEnums = new HashMap<>();
	private final Map<String, EnumInfo> enums = new HashMap<>();

	private static final class EnumInfo {
		final boolean bitmask;
		final boolean wide;
		/// Value names, mapped to whether they are an alias of another value.
		final Map<String, Boolean> values = new LinkedHashMap<>();

		EnumInfo(boolean bitmask, boolean wide) {
			this.bitmask = bitmask;
			this.wide = wide;
		}
	}

	private VulkanUnpickGenerator(LwjglBindings bindings, Element registry) {
		this.bindings = bindings;

		for (Element enumsElement : Xml.children(registry, "enums")) {
			String type = Xml.attribute(enumsElement, "type");

			if (!"enum".equals(type) && !"bitmask".equals(type)) {
				continue;
			}

			EnumInfo info = new EnumInfo("bitmask".equals(type), "64".equals(Xml.attribute(enumsElement, "bitwidth")));
			enums.put(enumsElement.getAttribute("name"), info);

			for (Element value : Xml.children(enumsElement, "enum")) {
				info.values.put(value.getAttribute("name"), Xml.attribute(value, "alias") != null);
			}
		}

		// Values added by extensions and later versions
		for (Element require : Xml.descendants(registry, "require")) {
			for (Element value : Xml.children(require, "enum")) {
				EnumInfo info = enums.get(Xml.attribute(value, "extends"));

				if (info != null) {
					info.values.putIfAbsent(value.getAttribute("name"), Xml.attribute(value, "alias") != null);
				}
			}
		}

		Map<String, String> aliases = new HashMap<>();
		Map<String, String> bitmaskValues = new HashMap<>();

		for (Element types : Xml.children(registry, "types")) {
			for (Element type : Xml.children(types, "type")) {
				String category = Xml.attribute(type, "category");

				if (!"enum".equals(category) && !"bitmask".equals(category)) {
					continue;
				}

				String name = Xml.attribute(type, "name");

				if (name == null) {
					name = Xml.childText(type, "name");
				}

				String alias = Xml.attribute(type, "alias");

				if (alias != null) {
					aliases.put(name, alias);
				} else if ("enum".equals(category)) {
					bitmaskValues.put(name, name);
				} else {
					String requires = Xml.attribute(type, "requires");
					String bitValues = requires != null ? requires : Xml.attribute(type, "bitvalues");

					if (bitValues != null) {
						bitmaskValues.put(name, bitValues);
					}
				}
			}
		}

		Set<String> typeNames = new HashSet<>(aliases.keySet());
		typeNames.addAll(bitmaskValues.keySet());

		for (String name : typeNames) {
			String resolved = name;

			for (int i = 0; i < 8 && aliases.containsKey(resolved); i++) {
				resolved = aliases.get(resolved);
			}

			String enumName = bitmaskValues.get(resolved);

			if (enumName != null && enums.containsKey(enumName)) {
				typeEnums.put(name, enumName);
			}
		}
	}

	public static String generate(LwjglBindings bindings, File registry) throws IOException {
		Element root = Xml.parse(registry);
		checkHeaderVersion(bindings, root, registry);
		return new VulkanUnpickGenerator(bindings, root).generate();
	}

	private static void checkHeaderVersion(LwjglBindings bindings, Element registry, File file) {
		Integer registryVersion = null;

		for (Element type : Xml.descendants(registry, "type")) {
			if ("define".equals(Xml.attribute(type, "category"))) {
				Matcher matcher = HEADER_VERSION.matcher(type.getTextContent());

				if (matcher.find()) {
					registryVersion = Integer.parseInt(matcher.group(1));
					break;
				}
			}
		}

		Integer lwjglVersion = bindings.getConstants("VK_HEADER_VERSION").stream()
				.map(constant -> constant.value().intValue())
				.findFirst()
				.orElse(null);

		if (registryVersion == null || !registryVersion.equals(lwjglVersion)) {
			throw new IllegalStateException("The Vulkan registry " + file.getName() + " is for header version " + registryVersion
					+ ", but LWJGL uses header version " + lwjglVersion + ". Update the vk.xml pin to the Vulkan-Docs tag v1.x." + lwjglVersion + ".");
		}
	}

	private String generate() {
		// Enum name to its group, empty if none of its values are in LWJGL
		Map<String, Optional<GroupDefinition>> groups = new HashMap<>();
		List<TargetMethod> targetMethods = new ArrayList<>();

		for (NativeMethod method : bindings.getMethods()) {
			TargetMethod.Builder builder = TargetMethod.Builder.builder(GeneratedDefinitions.toClassName(method.owner()), method.name(), method.desc());
			boolean any = false;

			for (int i = 0; i < method.paramTypes().length; i++) {
				GroupDefinition group = group(method.paramTypes()[i], groups);

				if (group != null) {
					builder.paramGroup(i, group.name());
					any = true;
				}
			}

			GroupDefinition returnGroup = group(method.returnType(), groups);

			if (returnGroup != null) {
				builder.returnGroup(returnGroup.name());
				any = true;
			}

			if (any) {
				targetMethods.add(builder.build());
			}
		}

		return GeneratedDefinitions.write(groups.values().stream().flatMap(Optional::stream).toList(), targetMethods);
	}

	/// Returns the group for a type, creating it if needed, or null if the type has no values in LWJGL.
	private @Nullable GroupDefinition group(@Nullable String type, Map<String, Optional<GroupDefinition>> groups) {
		String enumName = type == null ? null : typeEnums.get(type);
		return enumName == null ? null : groups.computeIfAbsent(enumName, name -> Optional.ofNullable(createGroup(name))).orElse(null);
	}

	private @Nullable GroupDefinition createGroup(String enumName) {
		EnumInfo info = enums.get(enumName);
		List<ConstantField> members = new ArrayList<>();
		Map<String, Boolean> isAlias = new HashMap<>();

		info.values.forEach((name, alias) -> {
			for (ConstantField constant : bindings.getConstants(name)) {
				members.add(constant);
				isAlias.put(name, alias);
			}
		});

		// Prefers the canonical name over its aliases, then the core classes, lowest version first
		members.sort(Comparator.comparing((ConstantField constant) -> isAlias.get(constant.name()))
				.thenComparingInt(constant -> classVersion(constant.owner()))
				.thenComparing(ConstantField::owner)
				.thenComparing(ConstantField::name));

		DataType dataType = info.wide ? DataType.LONG : DataType.INT;
		return GeneratedDefinitions.group(enumName, dataType, info.bitmask, "Generated from the `" + enumName + "` enum of the Vulkan registry.", members);
	}

	private static int classVersion(String owner) {
		Matcher matcher = CORE_CLASS.matcher(owner.substring(owner.lastIndexOf('/') + 1));
		return matcher.matches() ? Integer.parseInt(matcher.group(1)) : Integer.MAX_VALUE;
	}
}
