package io.mdse.ui;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.List;
import java.util.Set;

@Controller
@RequiredArgsConstructor
public class DesignController {
    
    private static final String WORKSPACE = "/schemas/{workspaceId:[A-Za-z0-9_-]{1,50}}";
    private static final String TABLE = WORKSPACE + "/tables/{tableName}";
    
    private final DesignService designs;
    private final ColumnTemplateRegistry templates;
    private final CodeService code;
    private final UiSettings settings;
    
    @GetMapping({"/", "/schemas"})
    public String home() {
        return "redirect:/schemas/default";
    }
    
    @GetMapping(WORKSPACE)
    public String showWorkspace(@PathVariable String workspaceId, Model model) {
        model.addAttribute("tables", designs.list(workspaceId));
        model.addAttribute("importFrom", settings.importFrom());
        return "workspace";
    }
    
    @PostMapping(WORKSPACE + "/tables")
    public String createTable(@PathVariable String workspaceId, @RequestParam String tableName,
                              @RequestParam(required = false) String schemaName,
                              @RequestParam(required = false) String description, RedirectAttributes redirect) {
        try {
            return toTable(workspaceId, designs.createTable(workspaceId, tableName, schemaName, description)
                    .getTableName(), redirect);
        } catch (DesignException e) {
            redirect.addFlashAttribute("problem", e.getMessage());
            return toWorkspace(workspaceId, redirect);
        }
    }
    
    @PostMapping(TABLE + "/delete")
    public String deleteTable(@PathVariable String workspaceId, @PathVariable String tableName,
                              RedirectAttributes redirect) {
        designs.deleteTable(workspaceId, tableName);
        redirect.addFlashAttribute("success", "Deleted the design of " + tableName);
        return toWorkspace(workspaceId, redirect);
    }
    
    @PostMapping(WORKSPACE + "/import")
    public String importTables(@PathVariable String workspaceId, @RequestParam(required = false) String tablePattern,
                               RedirectAttributes redirect) {
        try {
            DesignService.ImportResult result = designs.importTables(workspaceId, tablePattern);
            redirect.addFlashAttribute("success", "Imported " + count(result.imported(), "table")
                    + (result.skipped() == 0 ? "" : ". Skipped " + result.skipped() + " that were already here."));
        } catch (DesignException e) {
            redirect.addFlashAttribute("problem", e.getMessage());
        }
        return toWorkspace(workspaceId, redirect);
    }
    
    @GetMapping(TABLE)
    public String showTable(@PathVariable String workspaceId, @PathVariable String tableName, Model model) {
        model.addAttribute("table", designs.get(workspaceId, tableName));
        model.addAttribute("types", SqlType.values());
        model.addAttribute("templates", templates.getNonComposite());
        model.addAttribute("compositeTemplates", templates.getComposite());
        return "designer";
    }
    
    /** Answers with the list of columns, which htmx puts in place of the old one. */
    @PostMapping(TABLE + "/columns")
    public String addColumn(@PathVariable String workspaceId, @PathVariable String tableName,
                            @ModelAttribute ColumnForm form, Model model) {
        try {
            model.addAttribute("table", designs.addColumn(workspaceId, tableName, form));
        } catch (DesignException e) {
            model.addAttribute("columnError", e.getMessage());
            model.addAttribute("table", designs.get(workspaceId, tableName));
        }
        return "designer :: columns";
    }
    
    @PostMapping(TABLE + "/columns/{columnName}/delete")
    public String deleteColumn(@PathVariable String workspaceId, @PathVariable String tableName,
                               @PathVariable String columnName, RedirectAttributes redirect) {
        try {
            designs.deleteColumn(workspaceId, tableName, columnName);
            redirect.addFlashAttribute("success", "Deleted " + columnName);
        } catch (DesignException e) {
            redirect.addFlashAttribute("problem", e.getMessage());
        }
        return toTable(workspaceId, tableName, redirect);
    }
    
    @PostMapping(TABLE + "/templates")
    public String applyTemplate(@PathVariable String workspaceId, @PathVariable String tableName,
                                @RequestParam String templateName, RedirectAttributes redirect) {
        try {
            int added = designs.applyTemplate(workspaceId, tableName, templateName);
            redirect.addFlashAttribute("success", added == 0 ? "The table already has these columns"
                    : "Added " + count(added, "column"));
        } catch (DesignException e) {
            redirect.addFlashAttribute("problem", e.getMessage());
        }
        return toTable(workspaceId, tableName, redirect);
    }
    
    @GetMapping(WORKSPACE + "/code")
    public String showCode(@PathVariable String workspaceId, Model model) {
        model.addAttribute("tables", designs.list(workspaceId));
        return "generate";
    }
    
    @PostMapping(WORKSPACE + "/code")
    public Object downloadCode(@PathVariable String workspaceId, @RequestParam String packageName,
                               @RequestParam(defaultValue = "") Set<String> tableNames, RedirectAttributes redirect) {
        try {
            byte[] zip = code.zip(code.generate(designs.list(workspaceId).stream()
                    .filter(table -> tableNames.contains(table.getTableName())).toList(), packageName.strip()));
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + workspaceId + "-entities.zip\"")
                    .contentType(MediaType.parseMediaType("application/zip"))
                    .body(zip);
        } catch (DesignException e) {
            redirect.addFlashAttribute("problem", e.getMessage());
            redirect.addFlashAttribute("packageName", packageName);
            redirect.addFlashAttribute("chosen", List.copyOf(tableNames));
            redirect.addAttribute("ws", workspaceId);
            return "redirect:/schemas/{ws}/code";
        }
    }
    
    @ExceptionHandler(NotFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public String handleNotFound(NotFoundException e, Model model) {
        model.addAttribute("message", e.getMessage());
        return "error";
    }
    
    private static String toWorkspace(String workspaceId, RedirectAttributes redirect) {
        redirect.addAttribute("ws", workspaceId);
        return "redirect:/schemas/{ws}";
    }
    
    /** The names go in as attributes, so that they are encoded. */
    private static String toTable(String workspaceId, String tableName, RedirectAttributes redirect) {
        redirect.addAttribute("ws", workspaceId);
        redirect.addAttribute("tn", tableName);
        return "redirect:/schemas/{ws}/tables/{tn}";
    }
    
    private static String count(int number, String what) {
        return number + " " + what + (number == 1 ? "" : "s");
    }
}
