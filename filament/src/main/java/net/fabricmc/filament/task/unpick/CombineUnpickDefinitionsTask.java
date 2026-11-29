package net.fabricmc.filament.task.unpick;

import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;

import javax.inject.Inject;

import daomephsta.unpick.constantmappers.datadriven.parser.v3.UnpickV3Reader;
import daomephsta.unpick.constantmappers.datadriven.parser.v3.UnpickV3Writer;
import org.gradle.api.DefaultTask;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;
import org.gradle.workers.WorkAction;
import org.gradle.workers.WorkParameters;
import org.gradle.workers.WorkQueue;
import org.gradle.workers.WorkerExecutor;

public abstract class CombineUnpickDefinitionsTask extends DefaultTask {
	@InputFiles
	@PathSensitive(PathSensitivity.RELATIVE)
	public abstract ConfigurableFileCollection getInput();

	@OutputFile
	public abstract RegularFileProperty getOutput();

	@Inject
	protected abstract WorkerExecutor getWorkerExecutor();

	@TaskAction
	public void run() {
		WorkQueue workQueue = getWorkerExecutor().noIsolation();
		workQueue.submit(CombineAction.class, parameters -> {
			parameters.getInput().setFrom(getInput());
			parameters.getOutput().set(getOutput());
		});
	}

	public interface CombineParameters extends WorkParameters {
		ConfigurableFileCollection getInput();

		RegularFileProperty getOutput();
	}

	public abstract static class CombineAction implements WorkAction<CombineParameters> {
		@Inject
		public CombineAction() {
		}

		@Override
		public void execute() {
			try {
				File output = getParameters().getOutput().getAsFile().get();
				Files.createDirectories(output.toPath().getParent());

				UnpickV3Writer writer = new UnpickV3Writer();
				writer.visitHeader(4);

				for (UnpickFiles.UnpickFile file : UnpickFiles.find(getParameters().getInput())) {
					try (UnpickV3Reader reader = new UnpickV3Reader(new FileReader(file.file()))) {
						reader.accept(writer);
					}
				}

				Files.writeString(output.toPath(), writer.getOutput().replace(System.lineSeparator(), "\n"));
			} catch (IOException e) {
				throw new UncheckedIOException(e);
			}
		}
	}
}
