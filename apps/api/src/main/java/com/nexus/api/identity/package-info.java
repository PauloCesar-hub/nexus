/**
 * Identity bounded context: authentication, users, and (later) OAuth2/OIDC/PKCE.
 First bounded context implemented (project brief, section 9) - everything
 else depends on knowing who is making a request before asking what tenant
 they belong to.
 */
package com.nexus.api.identity;
