package com.gitpocket.app.dns;

import java.io.IOException;

/** Abstraction so DoH cache/validation logic can be unit-tested without real network I/O. */
public interface DohTransport {
    byte[] exchange(byte[] query) throws IOException;
}