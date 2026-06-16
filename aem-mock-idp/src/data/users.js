'use strict';

// Passwords stored in plain text for demo clarity only — never do this in production.
const users = [
  {
    id: 'testuser',
    password: 'password123',
    email: 'testuser@example.com',
    firstName: 'Test',
    lastName: 'User',
    groups: ['ext-content-authors'],
  },
  {
    id: 'adminuser',
    password: 'admin123',
    email: 'admin@example.com',
    firstName: 'Admin',
    lastName: 'User',
    groups: ['ext-content-authors', 'ext-site-admins'],
  },
];

const byId = Object.fromEntries(users.map((u) => [u.id, u]));

/** Returns user without the password field. */
function sanitize(user) {
  const { password, ...safe } = user;
  return safe;
}

module.exports = { users, byId, sanitize };
