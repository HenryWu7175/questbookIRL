package irlquestbook.backend;

import irlquestbook.shared.MoveQuestCommand;
import irlquestbook.shared.PageApi.*;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/** Local sandbox only. Keep these routes off until authentication and membership checks exist. */
@RestController
@Profile("local")
@RequestMapping("/api/v1/pages")
class PageController {
    private final PageService pages;

    PageController(PageService pages) {
        this.pages = pages;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Summary create(@RequestBody CreatePage request) {
        return pages.create(request);
    }

    @GetMapping
    List<Summary> list() {
        return pages.list();
    }

    @GetMapping("/{page}")
    Snapshot read(@PathVariable("page") UUID page) {
        return pages.read(page);
    }

    @PostMapping("/{page}/quests")
    @ResponseStatus(HttpStatus.CREATED)
    Marker add(@PathVariable("page") UUID page, @RequestBody CreateQuest request) {
        return pages.add(page, request);
    }

    @PostMapping("/{page}/quests/{quest}/moves")
    MoveResult move(
            @PathVariable("page") UUID page,
            @PathVariable("quest") UUID quest,
            @RequestBody MoveQuestCommand command) {
        return pages.move(page, quest, command);
    }
}
