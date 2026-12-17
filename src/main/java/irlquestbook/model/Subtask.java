package irlquestbook.model;

import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;

import java.util.Objects;
import java.util.UUID;

/** Observable checklist item. A change to completion invalidates the owning quest state. */
public class Subtask {
    private final UUID id;

    public UUID getId() {
        return id;
    }

    private final StringProperty name = new SimpleStringProperty("");
    private final BooleanProperty completed = new SimpleBooleanProperty(false);

    public Subtask(String name) {
        this(UUID.randomUUID(), name);
    }

    public Subtask(UUID id, String name) {
        this.id = Objects.requireNonNull(id);
        this.name.set(name);
    }

    public String getName() {
        return this.name.get();
    }

    public boolean getCompleted() {
        return this.completed.get();
    }

    public void setName(String name) {
        this.name.set(name);
    }

    public void setCompleted(boolean val) {
        this.completed.set(val);
    }

    public StringProperty nameProperty() {
        return name;
    }

    public BooleanProperty completedProperty() {
        return this.completed;
    }
}
