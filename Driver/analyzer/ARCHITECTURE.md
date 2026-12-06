# Analyzer architecture

## Human-language requirements

The `languages` list represents mandatory human-language requirements used by
the deterministic Candidate Fit filter. Extraction must ignore optional language
requirements, even when their proficiency level is stated.

This is a temporary limitation: the data and scoring model for representing
optional language requirements and accounting for them in Candidate Fit is not
ready. Until that model is introduced, optional languages must not cause a hard
rejection or affect Candidate Fit.
