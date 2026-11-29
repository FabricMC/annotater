package net.fabricmc.filament.task.unpick.generation.lwjgl;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import daomephsta.unpick.constantmappers.datadriven.tree.DataType;
import org.jspecify.annotations.Nullable;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

import net.fabricmc.filament.task.unpick.generation.ConstantField;

/// The constants and `@NativeType` annotated methods of the public classes in one LWJGL binding package.
public final class LwjglBindings {
	private static final String NATIVE_TYPE = "Lorg/lwjgl/system/NativeType;";

	private final Map<String, List<ConstantField>> constantsByName = new HashMap<>();
	private final List<NativeMethod> methods = new ArrayList<>();

	/// A public method with the C type of each `int` or `long` parameter, and of its return value, if annotated.
	public record NativeMethod(String owner, String name, String desc, @Nullable String[] paramTypes, @Nullable String returnType) {
	}

	/// Reads every public class directly (not recursively) in `packageName` (slashy such as `org/lwjgl/opengl`) from the jars.
	public static LwjglBindings read(Iterable<File> classpath, String packageName) throws IOException {
		LwjglBindings bindings = new LwjglBindings();
		String prefix = packageName + "/";

		for (File file : classpath) {
			if (!file.getName().endsWith(".jar")) {
				continue;
			}

			try (ZipFile jar = new ZipFile(file)) {
				for (ZipEntry entry : Collections.list(jar.entries())) {
					String name = entry.getName();

					if (name.startsWith(prefix) && name.endsWith(".class") && name.indexOf('/', prefix.length()) < 0) {
						try (InputStream in = jar.getInputStream(entry)) {
							new ClassReader(in).accept(bindings.new Reader(), ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
						}
					}
				}
			}
		}

		return bindings;
	}

	public List<ConstantField> getConstants(String name) {
		return constantsByName.getOrDefault(name, List.of());
	}

	public List<NativeMethod> getMethods() {
		return methods;
	}

	private static boolean isPublic(int access) {
		return (access & Opcodes.ACC_PUBLIC) != 0 && (access & Opcodes.ACC_SYNTHETIC) == 0;
	}

	private static boolean isUnpickable(Type type) {
		return type.getSort() == Type.INT || type.getSort() == Type.LONG;
	}

	private final class Reader extends ClassVisitor {
		private String owner;
		private boolean publicClass;

		Reader() {
			super(Opcodes.ASM9);
		}

		@Override
		public void visit(int version, int access, String name, String signature, String superName, String[] interfaces) {
			owner = name;
			publicClass = isPublic(access);
		}

		@Override
		public @Nullable FieldVisitor visitField(int access, String name, String descriptor, String signature, Object value) {
			int constant = Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL;

			if (publicClass && (access & constant) == constant) {
				DataType type = value instanceof Integer ? DataType.INT : value instanceof Long ? DataType.LONG : null;

				if (type != null) {
					constantsByName.computeIfAbsent(name, k -> new ArrayList<>()).add(new ConstantField(owner, name, type, (Number) value));
				}
			}

			return null;
		}

		@Override
		public @Nullable MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
			if (!publicClass || !isPublic(access) || (access & Opcodes.ACC_BRIDGE) != 0 || name.startsWith("<")) {
				return null;
			}

			Type[] params = Type.getArgumentTypes(descriptor);
			boolean unpickableReturn = isUnpickable(Type.getReturnType(descriptor));

			if (!unpickableReturn && Arrays.stream(params).noneMatch(LwjglBindings::isUnpickable)) {
				return null;
			}

			String[] paramTypes = new String[params.length];
			String[] returnType = new String[1];

			return new MethodVisitor(Opcodes.ASM9) {
				@Override
				public @Nullable AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
					return unpickableReturn ? nativeType(descriptor, type -> returnType[0] = type) : null;
				}

				@Override
				public @Nullable AnnotationVisitor visitParameterAnnotation(int parameter, String descriptor, boolean visible) {
					return parameter < params.length && isUnpickable(params[parameter]) ? nativeType(descriptor, type -> paramTypes[parameter] = type) : null;
				}

				@Override
				public void visitEnd() {
					if (returnType[0] != null || Arrays.stream(paramTypes).anyMatch(type -> type != null)) {
						methods.add(new NativeMethod(owner, name, descriptor, paramTypes, returnType[0]));
					}
				}
			};
		}

		private static @Nullable AnnotationVisitor nativeType(String descriptor, Consumer<String> consumer) {
			if (!NATIVE_TYPE.equals(descriptor)) {
				return null;
			}

			return new AnnotationVisitor(Opcodes.ASM9) {
				@Override
				public void visit(String name, Object value) {
					if ("value".equals(name)) {
						consumer.accept((String) value);
					}
				}
			};
		}
	}
}
