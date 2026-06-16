'use strict';

const { Router } = require('express');
const { byId } = require('../data/users');
const { groupPermissions } = require('../data/permissions');

const router = Router();

/**
 * GET /permissions/:userId
 *
 * Returns the aggregated JCR permissions for a user, derived from their group memberships.
 * Multiple groups may grant privileges on the same path — this endpoint merges them.
 *
 * AEM's repoinit scripts should stay in sync with the data in src/data/permissions.js.
 * This endpoint lets you verify what AEM *should* be enforcing for a given user.
 */
router.get('/:userId', (req, res) => {
  const user = byId[req.params.userId];
  if (!user) {
    return res.status(404).json({ error: `User not found: ${req.params.userId}` });
  }

  // Merge privileges per path across all groups the user belongs to
  const merged = new Map();
  for (const groupId of (user.groups || [])) {
    for (const entry of (groupPermissions[groupId] || [])) {
      if (!merged.has(entry.path)) {
        merged.set(entry.path, new Set());
      }
      for (const priv of entry.privileges) {
        merged.get(entry.path).add(priv);
      }
    }
  }

  const permissions = Array.from(merged.entries()).map(([path, privSet]) => ({
    path,
    privileges: Array.from(privSet).sort(),
  }));

  res.json({ userId: user.id, groups: user.groups, permissions });
});

module.exports = router;
