package net.fabricmc.filament.task.unpick.generation;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import javax.inject.Inject;

import org.gradle.api.DefaultTask;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.FileSystemOperations;
import org.gradle.api.tasks.OutputDirectory;
import org.gradle.api.tasks.TaskAction;

public abstract class UnpickGenerationTask extends DefaultTask {
	@OutputDirectory
	public abstract DirectoryProperty getOutput();

	@Inject
	protected abstract FileSystemOperations getFileSystemOperations();

	@TaskAction
	public void run() throws IOException {
		getFileSystemOperations().delete(spec -> spec.delete(getOutput()));
		Path output = getOutput().get().getAsFile().toPath();
		Files.createDirectories(output);
		generate(output);
	}

	protected abstract void generate(Path output) throws IOException;
}
