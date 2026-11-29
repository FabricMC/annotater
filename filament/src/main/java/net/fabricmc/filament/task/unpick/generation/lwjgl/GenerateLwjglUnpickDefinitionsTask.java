package net.fabricmc.filament.task.unpick.generation.lwjgl;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.tasks.Classpath;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;

import net.fabricmc.filament.task.unpick.generation.UnpickGenerationTask;

public abstract class GenerateLwjglUnpickDefinitionsTask extends UnpickGenerationTask {
	/// The classpath holding the LWJGL jars.
	@Classpath
	public abstract ConfigurableFileCollection getClasspath();

	/// The OpenGL registry, `gl.xml`.
	@InputFile
	@PathSensitive(PathSensitivity.NONE)
	public abstract RegularFileProperty getGlRegistry();

	/// The Vulkan registry, `vk.xml`
	@InputFile
	@PathSensitive(PathSensitivity.NONE)
	public abstract RegularFileProperty getVkRegistry();

	@Override
	protected void generate(Path output) throws IOException {
		LwjglBindings openGl = LwjglBindings.read(getClasspath(), OpenGlUnpickGenerator.PACKAGE);
		Files.writeString(output.resolve("opengl.unpick"), OpenGlUnpickGenerator.generate(openGl, getGlRegistry().get().getAsFile()));

		LwjglBindings vulkan = LwjglBindings.read(getClasspath(), VulkanUnpickGenerator.PACKAGE);
		Files.writeString(output.resolve("vulkan.unpick"), VulkanUnpickGenerator.generate(vulkan, getVkRegistry().get().getAsFile()));
	}
}
