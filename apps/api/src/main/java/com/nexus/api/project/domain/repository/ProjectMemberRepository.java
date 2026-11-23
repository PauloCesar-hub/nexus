package com.nexus.api.project.domain.repository;

import com.nexus.api.project.domain.model.ProjectMember;

/**
 * Deliberately just {@code save} - nothing queries project membership yet
 * (see {@code ProjectMember}'s Javadoc). Add the query methods a real
 * caller needs when that caller exists, not before.
 */
public interface ProjectMemberRepository {

    ProjectMember save(ProjectMember member);
}
