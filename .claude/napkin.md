# Napkin Runbook

## Execution & Validation

1. **[2026-12-04] Keep the MOT API pinned to a verified upstream revision.**
   Do instead: compile and test against the configured published artifact or a recorded upstream build.

## Domain Behavior Guardrails

1. **[2026-12-04] Preserve proxy-authenticated identity through MOT Waterdog fields.**
   Do instead: only set forwarded Waterdog identity after Transport handshake authentication and keep `use-waterdog` enabled.
