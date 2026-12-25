package dev.example.worldcore.api;

/** A failure to read or write stored data. */
public final class StorageException extends Exception {

    public StorageException(String message) {
        super(message);
    }

    public StorageException(String message, Throwable cause) {
        super(message, cause);
    }
}
