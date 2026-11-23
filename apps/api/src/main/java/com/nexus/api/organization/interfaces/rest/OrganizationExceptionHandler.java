package com.nexus.api.organization.interfaces.rest;

import com.nexus.api.organization.application.service.AlreadyMemberException;
import com.nexus.api.organization.application.service.LastOwnerException;
import com.nexus.api.organization.application.service.MemberNotFoundException;
import com.nexus.api.organization.application.service.OrganizationAccessDeniedException;
import com.nexus.api.organization.application.service.SlugAlreadyInUseException;
import com.nexus.api.organization.application.service.UserToAddNotFoundException;
import com.nexus.api.shared.interfaces.rest.ProblemResponse;
import java.util.Map;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = {OrganizationController.class, OrganizationMembersController.class})
@Order(Ordered.HIGHEST_PRECEDENCE + 10) // after FrameworkExceptionHandler, see its Javadoc
public class OrganizationExceptionHandler {

    @ExceptionHandler(SlugAlreadyInUseException.class)
    public ResponseEntity<Map<String, Object>> onSlugAlreadyInUse(SlugAlreadyInUseException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ProblemResponse.of(HttpStatus.CONFLICT, "slug_already_in_use", "That slug is already taken."));
    }

    @ExceptionHandler(OrganizationAccessDeniedException.class)
    public ResponseEntity<Map<String, Object>> onAccessDenied(OrganizationAccessDeniedException ex) {
        // 404, not 403, on purpose - see the exception's own Javadoc.
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ProblemResponse.of(HttpStatus.NOT_FOUND, "organization_not_found", "Organization not found."));
    }

    @ExceptionHandler(MemberNotFoundException.class)
    public ResponseEntity<Map<String, Object>> onMemberNotFound(MemberNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ProblemResponse.of(HttpStatus.NOT_FOUND, "member_not_found", ex.getMessage()));
    }

    @ExceptionHandler(UserToAddNotFoundException.class)
    public ResponseEntity<Map<String, Object>> onUserToAddNotFound(UserToAddNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ProblemResponse.of(HttpStatus.NOT_FOUND, "user_not_found", ex.getMessage()));
    }

    @ExceptionHandler(AlreadyMemberException.class)
    public ResponseEntity<Map<String, Object>> onAlreadyMember(AlreadyMemberException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ProblemResponse.of(HttpStatus.CONFLICT, "already_member", ex.getMessage()));
    }

    @ExceptionHandler(LastOwnerException.class)
    public ResponseEntity<Map<String, Object>> onLastOwner(LastOwnerException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ProblemResponse.of(HttpStatus.CONFLICT, "last_owner", ex.getMessage()));
    }
}
