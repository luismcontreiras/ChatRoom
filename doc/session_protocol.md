# Session Token Protocol Documentation

This document describes the protocol for session token-based authentication between the client and server applications.

## Overview

The session token system allows users to maintain their authentication state between connections. When a user logs in or creates an account, the server provides a session token that is stored locally on the client. This token can be used for subsequent connections without requiring the user to re-enter their credentials.

## Protocol Messages

### Initial Connection

1. When a client connects, the server sends `TOKEN_CHECK` to query if the client has a stored session token
2. Client responds with either:
   - `TOKEN:<token_value>` if a token exists
   - `NO_TOKEN` if no token is available

3. If token is sent, client also sends the saved room ID:
   - `ROOM_ID:<room_id>`

### Token Validation

1. After receiving a token, the server validates it and responds with:
   - `TOKEN_VALID:<username>` if the token is valid (includes the username)
   - `TOKEN_INVALID` if the token is invalid or expired

### New Token Creation

1. When a user logs in or creates a new account, the server sends:
   - `SESSION_TOKEN:<token_value>` with the newly generated token

### Room Changes

1. When a user changes rooms, the server sends:
   - `ROOM_ID:<room_id>` to notify the client about the new room

### Logout

1. When a user logs out, the client sends:
   - `/logout` command to the server
2. The server responds with:
   - `LOGOUT` to confirm the logout was processed

## Session File Format

The client stores session information in a `session.properties` file with the following keys:
- `username`: The username of the authenticated user
- `token`: The session token provided by the server
- `roomId`: The ID of the room the user was last in

## Security Considerations

- Tokens are generated using a cryptographically secure random number generator
- Tokens have an expiration time (7 days by default)
- The server maintains a map of valid tokens and their associated user IDs
- Tokens are invalidated on logout
- Expired tokens are automatically removed

## Example Flow

### New Session Creation

```
Client connects to server
Server: TOKEN_CHECK
Client: NO_TOKEN
Server: Welcome to the chat server!
... (login/registration process) ...
Server: SESSION_TOKEN:abcdef123456...
Client: (saves token locally)
```

### Reconnection with Token

```
Client connects to server
Server: TOKEN_CHECK
Client: TOKEN:abcdef123456...
Client: ROOM_ID:2
Server: TOKEN_VALID:username
Server: You have joined room: Room Name
```

### Invalid Token

```
Client connects to server
Server: TOKEN_CHECK
Client: TOKEN:expired_or_invalid_token
Server: TOKEN_INVALID
Server: Welcome to the chat server!
... (normal login process) ...
```

### Logout

```
Client: /logout
Server: LOGOUT
Client: (deletes local token)
``` 