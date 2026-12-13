package com.avrix.api.database;

/**
 * Machine-readable category of a failure reported by {@link DatabaseException}.
 */
public enum DatabaseError {

    /**
     * The submission was rejected because no free queue slot was left for the transaction.
     */
    QUEUE_FULL,

    /**
     * The database handle is closed or is closing and accepts no more work.
     */
    CLOSED,

    /**
     * SQLite reported that the database is locked or busy, for example because of a conflicting writer.
     */
    BUSY,

    /**
     * A constraint such as a unique, foreign key or not-null rule was violated.
     */
    CONSTRAINT,

    /**
     * The database file or the driver is unavailable, so the database cannot be opened or used.
     */
    UNAVAILABLE,

    /**
     * The statement failed for any other SQL reason.
     */
    SQL_ERROR
}
