package net.fabricmc.filament.task.unpick.generation;

import daomephsta.unpick.constantmappers.datadriven.tree.DataType;

/// @param owner The internal name of the class.
public record ConstantField(String owner, String name, DataType type, Number value) {
}
