const crypto = require('crypto');

function generateToken(length = 48) {
    return crypto.randomBytes(length).toString('base64url');
}

module.exports = { generateToken }; 