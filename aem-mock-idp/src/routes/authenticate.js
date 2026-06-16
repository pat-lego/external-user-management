'use strict';

const { Router } = require('express');
const { byId, sanitize } = require('../data/users');

const router = Router();

/**
 * POST /authenticate
 * Body: { "username": "...", "password": "..." }
 *
 * Returns the user profile (without password) on success.
 * Credentials must be in the request body, not the URL.
 */
router.post('/', (req, res) => {
  const { username, password } = req.body;

  if (!username || !password) {
    return res.status(400).json({ error: 'username and password are required in the request body' });
  }

  const user = byId[username];
  if (!user || user.password !== password) {
    // Identical response for missing user vs wrong password — avoids user enumeration
    return res.status(401).json({ error: 'Invalid credentials' });
  }

  res.json(sanitize(user));
});

module.exports = router;
