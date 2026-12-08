package io.github.mothlight

/** Optional diagnostic for the current plan of a generated equality lookup, not a past app query. */
interface DatabaseLookupPlanner {
    suspend fun explainLookup(table: String, column: String): DatabaseLookupPlan
}

/** SQLite's advisory descriptions, in returned order. No execution timings or bound values. */
data class DatabaseLookupPlan(val steps: List<String>, val truncated: Boolean = false)
