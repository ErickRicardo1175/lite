package com.erick.autolitematica;

public enum BuildOrder {
    BOTTOM_UP("Abajo -> Arriba"),
    TOP_DOWN("Arriba -> Abajo"),
    NEAREST("Más cercano");

    private final String label;

    BuildOrder(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }

    public BuildOrder next() {
        BuildOrder[] values = values();
        return values[(this.ordinal() + 1) % values.length];
    }
}
