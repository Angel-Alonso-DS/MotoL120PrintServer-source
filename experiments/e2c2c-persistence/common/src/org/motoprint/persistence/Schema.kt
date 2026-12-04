// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.persistence

object Schema {
    const val VERSION = 1
    val statements = listOf(
        "CREATE TABLE settings (id INTEGER PRIMARY KEY CHECK(id=1), schema_version INTEGER NOT NULL, mode TEXT NOT NULL CHECK(mode='SIMULATION_ONLY'))",
        "CREATE TABLE generations (id TEXT PRIMARY KEY, slot INTEGER NOT NULL UNIQUE CHECK(slot=1), state TEXT NOT NULL CHECK(state IN ('IMPORTING','PREPARED','RESERVED','STARTED','COMPLETED','UNCERTAIN','ABORTED')), expected_len INTEGER NOT NULL CHECK(expected_len BETWEEN 1 AND 1674316), sha256 TEXT NOT NULL, used INTEGER NOT NULL CHECK(used IN (0,1)), job_id TEXT, read_bytes INTEGER NOT NULL DEFAULT 0 CHECK(read_bytes>=0 AND read_bytes<=expected_len), accepted INTEGER NOT NULL DEFAULT 0 CHECK(accepted>=0 AND accepted<=read_bytes), calls INTEGER NOT NULL DEFAULT 0 CHECK(calls>=0), outcome TEXT, error TEXT, CHECK(accepted=0 OR calls>0), CHECK((used=0 AND job_id IS NULL AND state IN ('IMPORTING','PREPARED')) OR (used=1 AND job_id IS NOT NULL AND state IN ('RESERVED','STARTED','COMPLETED','UNCERTAIN','ABORTED'))))",
        "CREATE TABLE chunks (generation_id TEXT NOT NULL REFERENCES generations(id), ordinal INTEGER NOT NULL CHECK(ordinal>=0), payload BLOB NOT NULL CHECK(length(payload) BETWEEN 1 AND 16384), PRIMARY KEY(generation_id,ordinal))"
    )
}
