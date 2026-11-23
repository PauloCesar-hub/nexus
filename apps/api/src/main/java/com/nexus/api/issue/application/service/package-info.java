/**
 * Issue application services: create, access (third link of the
 * Issue -> Project -> Organization tenant chain), and
 * {@code ChangeIssueStatusService}, the first code exercising optimistic
 * locking under real concurrency.
 */
package com.nexus.api.issue.application.service;
