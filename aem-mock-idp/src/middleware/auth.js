'use strict';

/**
 * Validates the Authorization: Bearer <token> header on every request.
 * The expected token is read from the API_KEY environment variable.
 */
function requireBearerToken(req, res, next) {
  const authHeader = req.headers['authorization'];
  if (!authHeader || !authHeader.startsWith('Bearer ')) {
    return res.status(401).json({ error: 'Missing or malformed Authorization header. Expected: Bearer <token>' });
  }

  const token = authHeader.slice('Bearer '.length);
  if (token !== process.env.API_KEY) {
    return res.status(401).json({ error: 'Invalid API key' });
  }

  next();
}

module.exports = { requireBearerToken };
