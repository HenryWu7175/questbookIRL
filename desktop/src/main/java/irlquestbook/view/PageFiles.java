package irlquestbook.view;

import irlquestbook.model.*;
import irlquestbook.service.PageTemplate;

import javafx.concurrent.Task;
import javafx.scene.control.*;
import javafx.stage.*;

import java.io.*;
import java.nio.file.Path;
import java.util.*;

/** Native file dialogs and page selection. Only a successful import changes the book. */
final class PageFiles {
    private PageFiles() {}

    private static FileChooser chooser(String title) {
        FileChooser chooser = new FileChooser();
        chooser.setTitle(title);
        chooser.getExtensionFilters()
                .add(new FileChooser.ExtensionFilter("Quest pages and books (*.json)", "*.json"));
        return chooser;
    }

    static void importPage(Window owner, QuestBook book) {
        File file = chooser("Import Page").showOpenDialog(owner);
        if (file == null) return;
        Task<List<PageTemplate>> read =
                new Task<>() {
                    @Override
                    protected List<PageTemplate> call() throws IOException {
                        return PageTemplate.read(file.toPath());
                    }
                };
        read.setOnFailed(event -> report(owner, read.getException()));
        read.setOnSucceeded(
                event -> {
                    if (!owner.isShowing()) return;
                    List<PageTemplate> pages = read.getValue();
                    int index = 0;
                    if (pages.size() > 1) {
                        List<String> names = new ArrayList<>();
                        for (int i = 0; i < pages.size(); i++)
                            names.add((i + 1) + ". " + pages.get(i).name());
                        ChoiceDialog<String> dialog = new ChoiceDialog<>(names.getFirst(), names);
                        dialog.initOwner(owner);
                        dialog.setTitle("Import Page");
                        dialog.setHeaderText("Choose a page to import");
                        index = names.indexOf(dialog.showAndWait().orElse(null));
                        if (index < 0) return;
                    }
                    book.addPage(pages.get(index).createPage());
                });
        Thread.startVirtualThread(read);
    }

    static void exportPage(Window owner, Page page) {
        FileChooser save = chooser("Save page template");
        save.setInitialFileName("page-template.json");
        File file = save.showSaveDialog(owner);
        if (file == null) return;
        try {
            Path target = file.toPath().toAbsolutePath().normalize();
            Path active =
                    Path.of(System.getProperty("user.home"), ".irlquestbook", "questbook.json");
            if (target.equals(active)
                    || (active.toFile().exists()
                            && file.exists()
                            && java.nio.file.Files.isSameFile(target, active))) {
                throw new IOException("Choose a file other than the active quest book.");
            }
            PageTemplate.copy(page.getName(), page.getQuests()).write(target);
        } catch (IOException error) {
            report(owner, error);
        }
    }

    private static void report(Window owner, Throwable error) {
        Alert alert = new Alert(Alert.AlertType.ERROR, error.getMessage(), ButtonType.OK);
        alert.initOwner(owner);
        alert.setHeaderText("Could not open or save the page template");
        alert.showAndWait();
    }
}
