package net.fabricmc.filament.task.unpick;

import java.io.File;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.gradle.api.file.FileCollection;

final class UnpickFiles {
	private UnpickFiles() {
	}

	record UnpickFile(String relativePath, File file) {
	}

	static List<UnpickFile> find(FileCollection files) {
		List<UnpickFile> result = new ArrayList<>();

		files.getAsFileTree().visit(details -> {
			if (!details.isDirectory() && details.getName().endsWith(".unpick")) {
				result.add(new UnpickFile(details.getRelativePath().getPathString(), details.getFile()));
			}
		});

		result.sort(Comparator.comparing(UnpickFile::relativePath).thenComparing(UnpickFile::file));
		return result;
	}
}
