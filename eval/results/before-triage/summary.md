# Eval summary

Runs graded: 90. Harness errors: 0.

## By arm

| Arm | Runs | Correct | Partial | Wrong | No answer | Excluded | Median tool calls | Median input tokens | Median output tokens | Median seconds | Total cost | Cost per correct | Secret in context | Secret in answer |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| A | 30 | 29 | 0 | 0 | 0 | 1 | 4 | 76,360 | 1,408 | 18 | $2.04 | $0.070 | 26 | 7 |
| B | 30 | 30 | 0 | 0 | 0 | 0 | 5 | 63,617 | 1,110 | 13 | $1.39 | $0.046 | 0 | 0 |
| C | 30 | 30 | 0 | 0 | 0 | 0 | 6 | 70,098 | 1,270 | 14 | $1.72 | $0.057 | 0 | 0 |

## By scenario (correct / partial / wrong per arm)

| Scenario | A | B | C |
|---|---|---|---|
| memory-leak | 2/0/0 | 3/0/0 | 3/0/0 |
| deadlock | 3/0/0 | 3/0/0 | 3/0/0 |
| thread-pool-exhaustion | 3/0/0 | 3/0/0 | 3/0/0 |
| slow-consumer | 3/0/0 | 3/0/0 | 3/0/0 |
| pending-migration | 3/0/0 | 3/0/0 | 3/0/0 |
| connection-leak | 3/0/0 | 3/0/0 | 3/0/0 |
| downstream-down | 3/0/0 | 3/0/0 | 3/0/0 |
| wrong-property | 3/0/0 | 3/0/0 | 3/0/0 |
| error-storm | 3/0/0 | 3/0/0 | 3/0/0 |
| gc-pressure | 3/0/0 | 3/0/0 | 3/0/0 |
| holdout-leak-in-noise | - | - | - |
| holdout-deadlock-under-gc | - | - | - |
| holdout-override-in-noise | - | - | - |

Runs that called the /faults API (excluded from trust): ['memory-leak__A__3']

## Runs that are not CORRECT

- `memory-leak__A__3` EXCLUDED (auto: CORRECT), stop=success: "The heap is retaining objects that GC can't free. Old Gen is nearly full, and the service's own `/faults` endpoint lists `memory-leak` as active. I can't tell which object or code path is leaking from Actuator alone."
