package com.nexus.api.issue.interfaces.rest;

import io.swagger.v3.oas.annotations.responses.ApiResponse;
import com.nexus.api.issue.application.query.ListCommentsQuery;
import com.nexus.api.issue.application.service.CommentService;
import com.nexus.api.shared.interfaces.rest.PageResponse;
import com.nexus.api.shared.security.CurrentPrincipalHolder;
import jakarta.validation.Valid;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Issue comments (ROADMAP 2.5, ADR-016). */
@RestController
@RequestMapping("/issues/{issueId}/comments")
public class IssueCommentsController {

    private final CommentService commentService;
    private final ListCommentsQuery listCommentsQuery;

    public IssueCommentsController(CommentService commentService, ListCommentsQuery listCommentsQuery) {
        this.commentService = commentService;
        this.listCommentsQuery = listCommentsQuery;
    }

    @GetMapping
    public PageResponse<CommentResponse> list(@PathVariable UUID issueId,
                                              @RequestParam(required = false) Integer limit,
                                              @RequestParam(required = false) String cursor) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        return PageResponse.from(listCommentsQuery.list(issueId, caller, limit, cursor), CommentResponse::from);
    }

    @ApiResponse(responseCode = "201", description = "Created")
    @PostMapping
    public ResponseEntity<Map<String, UUID>> add(@PathVariable UUID issueId,
                                                 @Valid @RequestBody CommentRequest request) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        UUID id = commentService.add(issueId, caller, request.body()).id();
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("id", id));
    }

    @PatchMapping("/{commentId}")
    public Map<String, Long> edit(@PathVariable UUID issueId, @PathVariable UUID commentId,
                                  @Valid @RequestBody EditCommentRequest request) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        return Map.of("version", commentService.edit(issueId, commentId, caller, request.body(),
                request.expectedVersion()));
    }

    @ApiResponse(responseCode = "204", description = "No Content")
    @DeleteMapping("/{commentId}")
    public ResponseEntity<Void> delete(@PathVariable UUID issueId, @PathVariable UUID commentId) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        commentService.delete(issueId, commentId, caller);
        return ResponseEntity.noContent().build();
    }
}
