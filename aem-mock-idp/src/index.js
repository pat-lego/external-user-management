'use strict';

require('dotenv').config();

const express = require('express');
const morgan = require('morgan');
const { requireBearerToken } = require('./middleware/auth');

const app = express();
const PORT = process.env.PORT || 3000;

if (!process.env.API_KEY) {
  console.error('ERROR: API_KEY environment variable is not set. Copy .env.example to .env and set a value.');
  process.exit(1);
}

app.use(morgan('dev'));
app.use(express.json());

// Every route requires a valid Bearer token
app.use(requireBearerToken);

app.use('/authenticate', require('./routes/authenticate'));
app.use('/users',        require('./routes/users'));
app.use('/groups',       require('./routes/groups'));
app.use('/permissions',  require('./routes/permissions'));

app.get('/health', (_req, res) => res.json({ status: 'ok' }));

app.listen(PORT, () => {
  console.log(`Mock IDP running on http://localhost:${PORT}`);
  console.log('Endpoints:');
  console.log('  POST /authenticate      { username, password }');
  console.log('  GET  /users             list all users');
  console.log('  GET  /users/:id         get user by id');
  console.log('  GET  /groups            list all groups');
  console.log('  GET  /groups/:id        get group by id');
  console.log('  GET  /permissions/:id   aggregated permissions for user');
});
