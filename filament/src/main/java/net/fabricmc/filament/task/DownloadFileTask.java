package net.fabricmc.filament.task;

import java.net.URISyntaxException;

import org.gradle.api.DefaultTask;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.TaskAction;

import net.fabricmc.loom.util.download.Download;
import net.fabricmc.loom.util.download.DownloadException;

public abstract class DownloadFileTask extends DefaultTask {
	@Input
	public abstract Property<String> getUrl();

	@Input
	public abstract Property<String> getSha1();

	@OutputFile
	public abstract RegularFileProperty getOutput();

	@TaskAction
	public void run() throws URISyntaxException, DownloadException {
		Download.create(getUrl().get())
				.sha1(getSha1().get())
				.downloadPath(getOutput().get().getAsFile().toPath());
	}
}
