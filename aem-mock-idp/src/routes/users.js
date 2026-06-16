'use strict';

const { Router } = require('express');
const { users, byId, sanitize } = require('../data/users');

const router = Router();

/** GET /users — list all users (passwords excluded) */
router.get('/', (req, res) => {
  res.json(users.map(sanitize));
});

/** GET /users/:userId — get a single user */
router.get('/:userId', (req, res) => {
  const user = byId[req.params.userId];
  if (!user) {
    return res.status(404).json({ error: `User not found: ${req.params.userId}` });
  }
  res.json(sanitize(user));
});

module.exports = router;
