# Expected facts

For remote vacancies, `location` does not affect remote eligibility, which is
checked through `remote_type` and `remote_scope`. These fixtures therefore use
`"location": "*"` to exclude location from fact comparison. Office and hybrid
vacancies retain their expected locations.
