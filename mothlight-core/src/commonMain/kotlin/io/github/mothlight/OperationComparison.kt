package io.github.mothlight

/** Two retained steps with the same explicit key and different recorded outcomes. */
data class OperationCheckpointDifference(
    val key: OperationStepKey.Checkpoint,
    val baseline: OperationStep,
    val compared: OperationStep,
)

data class OperationComparison(
    val matchedCheckpointCount: Int,
    val differences: List<OperationCheckpointDifference>,
    val hasDroppedSteps: Boolean,
)

/**
 * Matches keys present exactly once in each retained history. Does not match by label,
 * elapsed time, sequence position or proximity. Differences follow the baseline's recorded order,
 * not causal order; unpaired checkpoints are not evidence that a step never ran.
 */
fun compareOperationCheckpoints(baseline: OperationSnapshot, compared: OperationSnapshot): OperationComparison {
    val baselineKeys = baseline.steps.groupBy { it.key }
    val comparedKeys = compared.steps.groupBy { it.key }
    var matched = 0
    val differences = buildList {
        for (step in baseline.steps) {
            val key = step.key
            if (key !is OperationStepKey.Checkpoint || baselineKeys[key].orEmpty().size != 1) continue
            val candidates = comparedKeys[key].orEmpty()
            if (candidates.size != 1) continue
            matched++
            val other = candidates.single()
            if (step.outcome != other.outcome) add(OperationCheckpointDifference(key, step, other))
        }
    }
    return OperationComparison(
        matchedCheckpointCount = matched,
        differences = differences,
        hasDroppedSteps = baseline.droppedStepCount > 0 || compared.droppedStepCount > 0,
    )
}
