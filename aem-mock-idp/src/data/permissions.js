'use strict';

/**
 * Defines which JCR privileges each group grants on which content paths.
 * AEM's repoinit scripts should mirror these entries as ACEs.
 * This endpoint lets the external service be the single source of truth for permissions.
 */
const groupPermissions = {
  'content-authors': [
    { path: '/content/mysite', privileges: ['jcr:read', 'jcr:write'] },
    { path: '/content/dam/mysite', privileges: ['jcr:read'] },
  ],
  'site-admins': [
    { path: '/content/mysite', privileges: ['jcr:read', 'jcr:write', 'jcr:modifyAccessControl'] },
    { path: '/content/dam/mysite', privileges: ['jcr:read', 'jcr:write', 'dam:upload'] },
    { path: '/conf/mysite', privileges: ['jcr:read', 'rep:write'] },
  ],
};

module.exports = { groupPermissions };
