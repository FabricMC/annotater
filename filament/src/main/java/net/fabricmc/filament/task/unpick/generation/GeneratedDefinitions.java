package net.fabricmc.filament.task.unpick.generation;

import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import daomephsta.unpick.constantmappers.datadriven.parser.v3.UnpickV3Writer;
import daomephsta.unpick.constantmappers.datadriven.tree.DataType;
import daomephsta.unpick.constantmappers.datadriven.tree.GroupDefinition;
import daomephsta.unpick.constantmappers.datadriven.tree.TargetMethod;
import daomephsta.unpick.constantmappers.datadriven.tree.expr.FieldExpression;
import org.jspecify.annotations.Nullable;

/// Helpers for building generated unpick definitions and writing them in a deterministic order.
public final class GeneratedDefinitions {
	private GeneratedDefinitions() {
	}

	/// Builds a named group from constants given most preferred first, or returns null if none has the data type.
	public static @Nullable GroupDefinition group(String name, DataType dataType, boolean flags, String docs, List<ConstantField> constants) {
		Map<Long, ConstantField> byValue = new LinkedHashMap<>();

		for (ConstantField constant : constants) {
			if (constant.type() == dataType) {
				byValue.putIfAbsent(constant.value().longValue(), constant);
			}
		}

		if (byValue.isEmpty()) {
			return null;
		}

		GroupDefinition.Builder builder = GroupDefinition.Builder.named(dataType, name).docs(docs);

		if (flags) {
			builder.flags();
		}

		byValue.values().stream()
				.sorted(Comparator.comparingLong((ConstantField constant) -> constant.value().longValue()).thenComparing(ConstantField::name))
				.forEach(constant -> builder.constant(new FieldExpression(toClassName(constant.owner()), constant.name(), null, true)));
		return builder.build();
	}

	/// Writes the groups, sorted, to unpick format.
	public static String write(Collection<GroupDefinition> groups, Collection<TargetMethod> targetMethods) {
		UnpickV3Writer writer = new UnpickV3Writer();
		writer.visitHeader(4);

		groups.stream()
				.sorted(Comparator.comparing(GroupDefinition::name))
				.forEach(writer::visitGroupDefinition);
		targetMethods.stream()
				.sorted(Comparator.comparing(TargetMethod::className).thenComparing(TargetMethod::methodName).thenComparing(TargetMethod::methodDesc))
				.forEach(writer::visitTargetMethod);

		return writer.getOutput().replace(System.lineSeparator(), "\n");
	}

	public static String toClassName(String internalName) {
		return internalName.replace('/', '.');
	}
}
