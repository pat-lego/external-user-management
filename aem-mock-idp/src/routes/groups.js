'use strict';

const { Router } = require('express');
const { groups, byId } = require('../data/groups');

const router = Router();

/** GET /groups — list all groups */
router.get('/', (req, res) => {
  res.json(groups);
});

/** GET /groups/:groupId — get a single group */
router.get('/:groupId', (req, res) => {
  const group = byId[req.params.groupId];
  if (!group) {
    return res.status(404).json({ error: `Group not found: ${req.params.groupId}` });
  }
  res.json(group);
});

module.exports = router;
