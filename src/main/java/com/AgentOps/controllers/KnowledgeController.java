package com.AgentOps.controllers;

import com.AgentOps.knowledge.KnowledgeService;
import com.AgentOps.knowledge.KnowledgeService.KnowledgeDocument;
import com.AgentOps.knowledge.KnowledgeService.KnowledgePage;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.UUID;

@RestController
@RequestMapping("/api/admin/knowledge")
public class KnowledgeController {
    private final KnowledgeService knowledge;

    public KnowledgeController(KnowledgeService knowledge) {
        this.knowledge = knowledge;
    }

    @GetMapping
    public KnowledgePage list(@RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return knowledge.list(page, size);
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public KnowledgeDocument create(@RequestParam MultipartFile file, @RequestParam String source, @RequestParam String category) {
        return knowledge.ingest(null, null, file, source, category);
    }

    @PutMapping(path = "/{id}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public KnowledgeDocument replace(@PathVariable UUID id, @RequestParam @Min(1) int version, @RequestParam MultipartFile file,
            @RequestParam String source, @RequestParam String category) {
        return knowledge.ingest(id, version, file, source, category);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID id, @RequestParam @Min(1) int version) {
        knowledge.delete(id, version);
    }
}
