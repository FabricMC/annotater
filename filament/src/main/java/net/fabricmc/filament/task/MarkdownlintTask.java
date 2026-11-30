package net.fabricmc.filament.task;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

import javax.inject.Inject;

import org.gradle.api.DefaultTask;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.tasks.InputDirectory;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.TaskAction;
import org.gradle.process.ExecOperations;
import groovy.json.JsonOutput;

import net.fabricmc.filament.util.Mappings;
import net.fabricmc.mappingio.tree.MappingTree;

public abstract class MarkdownlintTask extends DefaultTask {
	@InputDirectory
	public abstract DirectoryProperty getMappings();

	@InputFile
	public abstract RegularFileProperty getScript();

	@Internal
	public abstract DirectoryProperty getWorkingDirectory();

	@Inject
	protected abstract ExecOperations getExecOperations();

	@TaskAction
	public void run() throws IOException {
		var tree = Mappings.read(getMappings().get().getAsFile().toPath());
		var comments = new TreeMap<String, String>();

		for (var claß : tree.getClasses()) {
			putInto(comments, claß);

			for (var field : claß.getFields()) {
				putInto(comments, field);
			}

			for (var method : claß.getMethods()) {
				putInto(comments, method);
			}
		}

		var standardInput = new ByteArrayInputStream(JsonOutput.toJson(comments).getBytes(StandardCharsets.UTF_8));

		getExecOperations().exec(spec -> {
			spec.setWorkingDir(getWorkingDirectory().get().getAsFile());
			spec.commandLine("node", getScript().get().getAsFile().getAbsolutePath());
			spec.setStandardInput(standardInput);
		});
	}

	private static void putInto(Map<String, String> comments, MappingTree.ElementMapping element) {
		comments.put(Mappings.key(element), Optional.ofNullable(element.getComment()).orElse(""));
	}
}
