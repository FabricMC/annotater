package net.fabricmc.filament;

import java.util.List;

import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.artifacts.Configuration;
import org.gradle.api.file.Directory;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.FileCollection;
import org.gradle.api.file.RegularFile;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.Sync;
import org.gradle.api.tasks.TaskContainer;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.api.tasks.javadoc.Javadoc;
import org.gradle.external.javadoc.StandardJavadocDocletOptions;
import org.gradle.jvm.toolchain.JavaLanguageVersion;
import org.gradle.jvm.toolchain.JavaToolchainService;
import org.gradle.jvm.toolchain.JvmVendorSpec;

import net.fabricmc.filament.task.CheckDecompileTask;
import net.fabricmc.filament.task.CheckMappingsTask;
import net.fabricmc.filament.task.ConvertMappingsTask;
import net.fabricmc.filament.task.DecompileTask;
import net.fabricmc.filament.task.DownloadFileTask;
import net.fabricmc.filament.task.DropCheckMappingsErrorsTask;
import net.fabricmc.filament.task.DropDecompileErrorsTask;
import net.fabricmc.filament.task.DropJavadocErrorsTask;
import net.fabricmc.filament.task.FixMappingsTask;
import net.fabricmc.filament.task.FormatMappingsTask;
import net.fabricmc.filament.task.JavaRuntimeJarTask;
import net.fabricmc.filament.task.unpick.CheckUnpickDefinitionsTask;
import net.fabricmc.filament.task.unpick.CombineUnpickDefinitionsTask;
import net.fabricmc.filament.task.unpick.UnpickJarTask;
import net.fabricmc.filament.task.unpick.generation.UnpickGenerationTask;
import net.fabricmc.filament.task.unpick.generation.lwjgl.GenerateLwjglUnpickDefinitionsTask;
import net.fabricmc.filament.util.FilamentConstants;
import net.fabricmc.loom.LoomGradleExtension;
import net.fabricmc.loom.api.LoomGradleExtensionAPI;

public final class FilamentGradlePlugin implements Plugin<Project> {
	private static final String ANNOTATER_TASK_GROUP = "annotater";

	/// The inputs shared by most tasks.
	///
	/// @param decompileClasspath the Minecraft libraries, and the extra annotations needed to decompile the game
	/// @param javaRuntimeJar the classes of the Java runtime
	private record Context(
			Project project,
			TaskContainer tasks,
			DirectoryProperty buildDir,
			Directory mappings,
			FileCollection minecraftJars,
			Configuration decompileClasspath,
			Provider<RegularFile> javaRuntimeJar
	) {
	}

	@Override
	public void apply(Project project) {
		project.getPluginManager().apply("net.fabricmc.fabric-loom");

		Context context = createContext(project);
		registerMcSrcTasks(context);
		TaskProvider<Sync> generateUnpickDefinitions = registerUnpickGenerationTasks(context);
		TaskProvider<UnpickJarTask> unpickJar = registerUnpickTasks(context, generateUnpickDefinitions);
		TaskProvider<DecompileTask> decompile = registerDecompileTasks(context, unpickJar);
		registerCheckTasks(context, decompile, unpickJar);
		registerDropInvalidTasks(context, decompile);

		// Miscellaneous
		context.tasks().register("convertMappings", ConvertMappingsTask.class, task -> {
			task.setGroup(ANNOTATER_TASK_GROUP);
			task.getMappings().set(context.mappings());
			task.getOutput().set(context.buildDir().file("mappings.tiny"));
		});
	}

	private static Context createContext(Project project) {
		TaskContainer tasks = project.getTasks();
		DirectoryProperty buildDir = project.getLayout().getBuildDirectory();
		Configuration minecraftLibraries = project.getConfigurations().getByName("minecraftLibraries");
		Configuration decompileClasspath = project.getConfigurations().create("decompileClasspath", configuration -> {
			configuration.setCanBeConsumed(false);
			configuration.extendsFrom(minecraftLibraries);
		});

		var minecraftJavaVersion = project.getProviders().provider(() -> {
			var versionInfo = LoomGradleExtension.get(project).getMinecraftProvider().getVersionInfo();
			return JavaLanguageVersion.of(versionInfo.javaVersion().majorVersion());
		});
		var javaLauncher = project.getExtensions().getByType(JavaToolchainService.class).launcherFor(spec -> {
			spec.getLanguageVersion().set(minecraftJavaVersion);
			spec.getVendor().set(JvmVendorSpec.MICROSOFT);
		});
		var javaRuntimeJar = tasks.register("javaRuntimeJar", JavaRuntimeJarTask.class, task -> {
			task.setGroup(ANNOTATER_TASK_GROUP);
			task.getJavaHome().set(javaLauncher.map(launcher -> launcher.getMetadata().getInstallationPath()));
			task.getOutput().set(buildDir.file("javaRuntime/java-runtime.jar"));
		});

		return new Context(
				project,
				tasks,
				buildDir,
				project.getLayout().getProjectDirectory().dir("mappings"),
				project.getExtensions().getByType(LoomGradleExtensionAPI.class).getNamedMinecraftJars(),
				decompileClasspath,
				javaRuntimeJar.flatMap(JavaRuntimeJarTask::getOutput)
		);
	}

	private static void registerMcSrcTasks(Context context) {
		var syncRuntimeLibs = context.tasks().register("syncRuntimeLibs", Sync.class, task -> {
			task.setGroup(ANNOTATER_TASK_GROUP);
			task.setDescription("Syncs Minecraft dependencies and Java runtime classes, excluding the Minecraft jars.");
			task.from(context.decompileClasspath());
			task.from(context.javaRuntimeJar());
			task.include("*.jar");
			task.into(context.buildDir().dir("runtime_libs"));
		});
		context.tasks().register("prepareMcSrc", task -> {
			task.setGroup(ANNOTATER_TASK_GROUP);
			task.setDescription("Prepares the project for mcsrc.");
			task.dependsOn(syncRuntimeLibs);
		});
	}

	private static TaskProvider<Sync> registerUnpickGenerationTasks(Context context) {
		TaskContainer tasks = context.tasks();
		DirectoryProperty buildDir = context.buildDir();

		// The registry versions are pinned by the build script, as they must match the LWJGL version
		var downloadGlRegistry = tasks.register("downloadGlRegistry", DownloadFileTask.class, task -> {
			task.setGroup(ANNOTATER_TASK_GROUP);
			task.setDescription("Downloads the OpenGL registry.");
			task.getOutput().set(buildDir.file("khronos/gl.xml"));
		});
		var downloadVkRegistry = tasks.register("downloadVkRegistry", DownloadFileTask.class, task -> {
			task.setGroup(ANNOTATER_TASK_GROUP);
			task.setDescription("Downloads the Vulkan registry.");
			task.getOutput().set(buildDir.file("khronos/vk.xml"));
		});
		var generateLwjglUnpickDefinitions = tasks.register("generateLwjglUnpickDefinitions", GenerateLwjglUnpickDefinitionsTask.class, task -> {
			task.setGroup(ANNOTATER_TASK_GROUP);
			task.setDescription("Generates unpick definitions for the OpenGL and Vulkan bindings of LWJGL.");
			task.getClasspath().from(context.decompileClasspath());
			task.getGlRegistry().set(downloadGlRegistry.flatMap(DownloadFileTask::getOutput));
			task.getVkRegistry().set(downloadVkRegistry.flatMap(DownloadFileTask::getOutput));
			task.getOutput().set(buildDir.dir("unpick/generators/lwjgl"));
		});

		return tasks.register("generateUnpickDefinitions", Sync.class, task -> {
			task.setGroup(ANNOTATER_TASK_GROUP);
			task.setDescription("Generates all unpick definitions.");
			task.from(generateLwjglUnpickDefinitions.flatMap(UnpickGenerationTask::getOutput), spec -> spec.into("lwjgl"));
			task.into(buildDir.dir("unpick/generated"));
		});
	}

	private static TaskProvider<UnpickJarTask> registerUnpickTasks(Context context, TaskProvider<Sync> generateUnpickDefinitions) {
		TaskContainer tasks = context.tasks();
		FileCollection unpickDefinitions = context.project().files(
				context.project().getLayout().getProjectDirectory().dir("unpick-definitions"),
				generateUnpickDefinitions
		);

		var checkUnpickDefinitions = tasks.register("checkUnpickDefinitions", CheckUnpickDefinitionsTask.class, task -> {
			task.setGroup(ANNOTATER_TASK_GROUP);
			task.getInput().from(unpickDefinitions);
			task.getClasspath().from(context.minecraftJars(), context.decompileClasspath(), context.javaRuntimeJar());
			// The task has no outputs, so it is not automatically ordered after clean
			task.mustRunAfter("clean");
		});
		var combineUnpickDefinitions = tasks.register("combineUnpickDefinitions", CombineUnpickDefinitionsTask.class, task -> {
			task.setGroup(ANNOTATER_TASK_GROUP);
			task.dependsOn(checkUnpickDefinitions);
			task.getInput().from(unpickDefinitions);
			task.getOutput().set(context.buildDir().file("unpick/definitions.unpick"));
		});

		return tasks.register("unpickJar", UnpickJarTask.class, task -> {
			task.setGroup(ANNOTATER_TASK_GROUP);
			task.setDescription("Applies unpick definitions to the Minecraft jar.");
			task.getInput().set(context.project().getLayout().file(context.minecraftJars().getElements().map(files -> {
				if (files.size() != 1) {
					throw new IllegalStateException("Unpick requires a single merged Minecraft jar");
				}

				return files.iterator().next().getAsFile();
			})));
			task.getUnpickDefinitions().set(combineUnpickDefinitions.flatMap(CombineUnpickDefinitionsTask::getOutput));
			task.getClasspath().from(context.decompileClasspath(), context.javaRuntimeJar());
			task.getOutput().set(context.buildDir().file("unpick/minecraft-unpicked.jar"));
		});
	}

	/// Registers the decompilation tasks, returning the task decompiling the documented classes without unpick.
	private static TaskProvider<DecompileTask> registerDecompileTasks(Context context, TaskProvider<UnpickJarTask> unpickJar) {
		TaskContainer tasks = context.tasks();
		DirectoryProperty buildDir = context.buildDir();

		tasks.register("decompileVineflower", DecompileTask.class, task -> {
			task.setGroup(ANNOTATER_TASK_GROUP);
			task.setDescription("Decompiles the whole game with unpick and javadocs applied.");
			task.getDecompileAll().set(true);
			task.getMappings().set(context.mappings());
			task.getMinecraftJars().from(unpickJar.flatMap(UnpickJarTask::getOutput));
			task.getLibraries().from(context.decompileClasspath());
			task.getOutput().set(buildDir.dir("vineflower"));
			task.getReport().set(buildDir.file("decompileVineflower/report.tsv"));
			task.getJavadocLines().set(buildDir.file("decompileVineflower/javadoc-lines.tsv"));
		});
		// Loom registers genSources after evaluation as a lifecycle task for its default decompiler.
		context.project().afterEvaluate(ignored -> tasks.named("genSources", task -> {
			task.setEnabled(false);
			// Gradle still runs the dependencies of a disabled task.
			task.setDependsOn(List.of());
		}));

		return tasks.register("decompile", DecompileTask.class, task -> {
			task.setGroup(ANNOTATER_TASK_GROUP);
			task.getMappings().set(context.mappings());
			task.getMinecraftJars().from(context.minecraftJars());
			task.getLibraries().from(context.decompileClasspath());
			task.getOutput().set(buildDir.dir("decompiled"));
			task.getReport().set(buildDir.file("decompile/report.tsv"));
			task.getJavadocLines().set(buildDir.file("decompile/javadoc-lines.tsv"));
		});
	}

	private static void registerCheckTasks(Context context, TaskProvider<DecompileTask> decompile, TaskProvider<UnpickJarTask> unpickJar) {
		TaskContainer tasks = context.tasks();

		// The check tasks have no outputs, so they are not automatically ordered after clean
		var checkMappings = tasks.register("checkMappings", CheckMappingsTask.class, task -> {
			task.setGroup(ANNOTATER_TASK_GROUP);
			task.getMappings().set(context.mappings());
			task.getMinecraftJars().from(context.minecraftJars());
			task.mustRunAfter("clean");
		});
		var checkDecompile = tasks.register("checkDecompile", CheckDecompileTask.class, task -> {
			task.setGroup(ANNOTATER_TASK_GROUP);
			task.getReport().set(decompile.flatMap(DecompileTask::getReport));
			task.mustRunAfter("clean");
		});

		// Checks the javadocs in the decompiled sources of the documented classes
		tasks.named("javadoc", Javadoc.class, task -> {
			task.setSource(decompile.flatMap(DecompileTask::getOutput));
			task.setClasspath(context.project().files(context.minecraftJars(), context.decompileClasspath()));

			// downcast, see https://github.com/gradle/gradle/issues/7038
			StandardJavadocDocletOptions options = (StandardJavadocDocletOptions) task.getOptions();
			// Gradle adds the leading "-"
			FilamentConstants.JAVADOC_OPTIONS.forEach(flag -> options.addBooleanOption(flag.substring(1), true));
		});

		tasks.named("check", task -> task.dependsOn(checkMappings, checkDecompile, unpickJar, "javadoc"));
	}

	/// Registers a pipeline fixing the mappings, each step dropping the mappings failing one of the checks.
	private static void registerDropInvalidTasks(Context context, TaskProvider<DecompileTask> decompile) {
		TaskContainer tasks = context.tasks();
		DirectoryProperty buildDir = context.buildDir();

		var dropCheckMappingsErrors = tasks.register("dropCheckMappingsErrors", DropCheckMappingsErrorsTask.class, task -> {
			task.setGroup(ANNOTATER_TASK_GROUP);
			task.getMappings().set(context.mappings());
			task.getMinecraftJars().from(context.minecraftJars());
			task.getOutput().set(buildDir.dir("fixedMappings/dropCheckMappingsErrors"));
		});
		var dropDecompileErrors = tasks.register("dropDecompileErrors", DropDecompileErrorsTask.class, task -> {
			task.setGroup(ANNOTATER_TASK_GROUP);
			task.getMappings().set(dropCheckMappingsErrors.flatMap(FixMappingsTask::getOutput));
			task.getReport().set(decompile.flatMap(DecompileTask::getReport));
			task.getOutput().set(buildDir.dir("fixedMappings/dropDecompileErrors"));
		});
		var dropJavadocErrors = tasks.register("dropJavadocErrors", DropJavadocErrorsTask.class, task -> {
			task.setGroup(ANNOTATER_TASK_GROUP);
			task.getMappings().set(dropDecompileErrors.flatMap(FixMappingsTask::getOutput));
			task.getSources().set(decompile.flatMap(DecompileTask::getOutput));
			task.getJavadocLines().set(decompile.flatMap(DecompileTask::getJavadocLines));
			task.getClasspath().from(context.minecraftJars(), context.decompileClasspath());
			task.getOutput().set(buildDir.dir("fixedMappings/dropJavadocErrors"));
		});
		var formatMappings = tasks.register("formatMappings", FormatMappingsTask.class, task -> {
			task.setGroup(ANNOTATER_TASK_GROUP);
			task.getMappings().set(dropJavadocErrors.flatMap(FixMappingsTask::getOutput));
			task.getOutput().set(buildDir.dir("fixedMappings/formatMappings"));
		});
		var dropInvalidMappings = tasks.register("dropInvalidMappings", Sync.class, task -> {
			task.setGroup(ANNOTATER_TASK_GROUP);
			task.setDescription("Drops the mappings failing the checks, replacing the mappings with the fixed mappings.");
			task.from(formatMappings.flatMap(FixMappingsTask::getOutput));
			task.into(context.mappings());
		});
		tasks.register("dropInvalid", task -> {
			task.setGroup(ANNOTATER_TASK_GROUP);
			task.setDescription("Drops everything failing the checks.");
			task.dependsOn(dropInvalidMappings);
		});
	}
}
