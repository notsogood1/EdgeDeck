package com.edgedeck.domain

/**
 * Pure compatibility rules (unit-tested). Inputs: what LiteRT-LM says about the file,
 * and what Android says about the device. No guessing beyond those facts.
 */
interface CompatibilityChecker {
    fun evaluate(entry: ModelEntry, device: DeviceProfile): CompatibilityReport
}
