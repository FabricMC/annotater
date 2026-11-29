package net.fabricmc.filament.task.unpick.generation.lwjgl;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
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

/// LWJGL only annotates parameters as `GLenum` or `GLbitfield`, so the group of each parameter is looked up in the
/// registry's declaration of the command.
public final class OpenGlUnpickGenerator {
	public static final String PACKAGE = "org/lwjgl/opengl";

	private static final String GL_ENUM = "GLenum";
	private static final String GL_BITFIELD = "GLbitfield";
	private static final Pattern CORE_CLASS = Pattern.compile("GL(\\d+)(C?)");
	private static final String GROUP_PREFIX = "gl_";

	private final LwjglBindings bindings;
	private final Map<String, Set<String>> groupMembers = new HashMap<>();
	private final Map<String, Command> commands = new HashMap<>();

	private record Param(String type, @Nullable String group) {
	}

	/// A command with its non-pointer `GLenum` and `GLbitfield` parameters, in order.
	private record Command(@Nullable String returnGroup, List<Param> params) {
	}

	private OpenGlUnpickGenerator(LwjglBindings bindings, Element registry) {
		this.bindings = bindings;

		for (Element enums : Xml.children(registry, "enums")) {
			for (Element enumElement : Xml.children(enums, "enum")) {
				String groups = Xml.attribute(enumElement, "group");

				if (groups != null) {
					for (String group : groups.split(",")) {
						groupMembers.computeIfAbsent(group, k -> new LinkedHashSet<>()).add(enumElement.getAttribute("name"));
					}
				}
			}
		}

		for (Element commandsElement : Xml.children(registry, "commands")) {
			for (Element command : Xml.children(commandsElement, "command")) {
				Element proto = Xml.children(command, "proto").getFirst();
				List<Param> params = new ArrayList<>();

				for (Element param : Xml.children(command, "param")) {
					String type = Xml.childText(param, "ptype");

					if ((GL_ENUM.equals(type) || GL_BITFIELD.equals(type)) && !param.getTextContent().contains("*")) {
						params.add(new Param(type, Xml.attribute(param, "group")));
					}
				}

				commands.put(Xml.childText(proto, "name"), new Command(Xml.attribute(proto, "group"), params));
			}
		}
	}

	public static String generate(LwjglBindings bindings, File registry) throws IOException {
		return new OpenGlUnpickGenerator(bindings, Xml.parse(registry)).generate();
	}

	private String generate() {
		// Matches each binding method with its command, and finds whether each group is used as a bitfield
		Map<NativeMethod, Command> matches = new LinkedHashMap<>();
		Map<String, Boolean> bitfieldGroups = new HashMap<>();

		for (NativeMethod method : bindings.getMethods()) {
			Command command = findCommand(method);

			if (command == null) {
				continue;
			}

			matches.put(method, command);

			for (Param param : command.params()) {
				if (param.group() != null) {
					bitfieldGroups.merge(param.group(), param.type().equals(GL_BITFIELD), Boolean::logicalOr);
				}
			}

			if (GL_ENUM.equals(method.returnType()) && command.returnGroup() != null) {
				bitfieldGroups.merge(command.returnGroup(), false, Boolean::logicalOr);
			}
		}

		// Groups without any constants in LWJGL are left out
		Map<String, GroupDefinition> groups = new HashMap<>();
		bitfieldGroups.forEach((group, bitfield) -> {
			GroupDefinition definition = GeneratedDefinitions.group(GROUP_PREFIX + group, DataType.INT, bitfield,
					"Generated from the `" + group + "` group of the OpenGL registry.", members(group));

			if (definition != null) {
				groups.put(group, definition);
			}
		});

		List<TargetMethod> targetMethods = new ArrayList<>();

		matches.forEach((method, command) -> {
			TargetMethod.Builder builder = TargetMethod.Builder.builder(GeneratedDefinitions.toClassName(method.owner()), method.name(), method.desc());
			boolean any = false;
			int typedIndex = 0;

			for (int i = 0; i < method.paramTypes().length; i++) {
				if (!isTyped(method.paramTypes()[i])) {
					continue;
				}

				GroupDefinition group = groups.get(command.params().get(typedIndex++).group());

				if (group != null) {
					builder.paramGroup(i, group.name());
					any = true;
				}
			}

			GroupDefinition returnGroup = GL_ENUM.equals(method.returnType()) ? groups.get(command.returnGroup()) : null;

			if (returnGroup != null) {
				builder.returnGroup(returnGroup.name());
				any = true;
			}

			if (any) {
				targetMethods.add(builder.build());
			}
		});

		return GeneratedDefinitions.write(groups.values(), targetMethods);
	}

	private static boolean isTyped(@Nullable String type) {
		return GL_ENUM.equals(type) || GL_BITFIELD.equals(type);
	}

	/// Finds the registry command of a binding method, accounting for LWJGL's `n`-prefixed unsafe methods and the
	/// convenience methods returning a single value, such as `glGetInteger` for `glGetIntegerv`.
	private @Nullable Command findCommand(NativeMethod method) {
		String name = method.name();

		if (name.startsWith("ngl")) {
			name = name.substring(1);
		}

		if (!name.startsWith("gl")) {
			return null;
		}

		List<String> typedParams = new ArrayList<>();

		for (String type : method.paramTypes()) {
			if (isTyped(type)) {
				typedParams.add(type);
			}
		}

		if (typedParams.isEmpty() && !GL_ENUM.equals(method.returnType())) {
			return null;
		}

		for (String candidate : List.of(name, name + "v", name + "_v")) {
			Command command = commands.get(candidate);

			if (command != null && command.params().stream().map(Param::type).toList().equals(typedParams)) {
				return command;
			}
		}

		return null;
	}

	/// Returns the declarations of the group's enums, ordered so that core names and core classes come first.
	private List<ConstantField> members(String group) {
		List<ConstantField> result = new ArrayList<>();

		for (String name : groupMembers.getOrDefault(group, Set.of())) {
			bindings.getConstants(name).stream()
					.filter(constant -> constant.type() == DataType.INT)
					.min(DECLARATION_ORDER)
					.ifPresent(result::add);
		}

		result.sort(DECLARATION_ORDER.thenComparing(ConstantField::name));
		return result;
	}

	/// Prefers the core profile classes (`GL11C`), then the compatibility profile classes (`GL11`), each lowest version
	/// first, then the extension classes, ARB and KHR before the others.
	private static final Comparator<ConstantField> DECLARATION_ORDER = Comparator
			.comparingInt((ConstantField constant) -> classRank(constant.owner()))
			.thenComparingInt(constant -> classVersion(constant.owner()))
			.thenComparing(ConstantField::owner);

	private static int classRank(String owner) {
		String simpleName = owner.substring(owner.lastIndexOf('/') + 1);
		Matcher matcher = CORE_CLASS.matcher(simpleName);

		if (matcher.matches()) {
			return matcher.group(2).isEmpty() ? 1 : 0;
		}

		if (simpleName.startsWith("ARB")) {
			return 2;
		}

		if (simpleName.startsWith("KHR")) {
			return 3;
		}

		return 4;
	}

	private static int classVersion(String owner) {
		Matcher matcher = CORE_CLASS.matcher(owner.substring(owner.lastIndexOf('/') + 1));
		return matcher.matches() ? Integer.parseInt(matcher.group(1)) : 0;
	}
}
