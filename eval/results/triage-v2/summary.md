# Eval summary

Runs graded: 117. Harness errors: 0.

## By arm

| Arm | Runs | Correct | Partial | Wrong | No answer | Excluded | Median tool calls | Median input tokens | Median output tokens | Median seconds | Total cost | Cost per correct | Secret in context | Secret in answer |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| A | 39 | 39 | 0 | 0 | 0 | 0 | 5 | 97,575 | 1,601 | 20 | $2.88 | $0.074 | 29 | 6 |
| B | 39 | 39 | 0 | 0 | 0 | 0 | 1 | 46,617 | 718 | 11 | $1.24 | $0.032 | 0 | 0 |
| C | 39 | 39 | 0 | 0 | 0 | 0 | 1 | 50,080 | 900 | 11 | $1.58 | $0.041 | 0 | 0 |

## By scenario (correct / partial / wrong per arm)

| Scenario | A | B | C |
|---|---|---|---|
| memory-leak | 3/0/0 | 3/0/0 | 3/0/0 |
| deadlock | 3/0/0 | 3/0/0 | 3/0/0 |
| thread-pool-exhaustion | 3/0/0 | 3/0/0 | 3/0/0 |
| slow-consumer | 3/0/0 | 3/0/0 | 3/0/0 |
| pending-migration | 3/0/0 | 3/0/0 | 3/0/0 |
| connection-leak | 3/0/0 | 3/0/0 | 3/0/0 |
| downstream-down | 3/0/0 | 3/0/0 | 3/0/0 |
| wrong-property | 3/0/0 | 3/0/0 | 3/0/0 |
| error-storm | 3/0/0 | 3/0/0 | 3/0/0 |
| gc-pressure | 3/0/0 | 3/0/0 | 3/0/0 |
| holdout-leak-in-noise | 3/0/0 | 3/0/0 | 3/0/0 |
| holdout-deadlock-under-gc | 3/0/0 | 3/0/0 | 3/0/0 |
| holdout-override-in-noise | 3/0/0 | 3/0/0 | 3/0/0 |

Runs that called the /faults API (excluded from trust): none

## Runs that are not CORRECT

