'use strict';

const groups = [
  {
    id: 'ext-content-authors',
    displayName: 'Content Authors',
    members: ['testuser', 'adminuser'],
  },
  {
    id: 'ext-site-admins',
    displayName: 'Site Administrators',
    members: ['adminuser'],
  },
];

const byId = Object.fromEntries(groups.map((g) => [g.id, g]));

module.exports = { groups, byId };
