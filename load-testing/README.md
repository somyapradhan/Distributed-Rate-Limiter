# Vegeta load testing

The script generates a Vegeta target file with 1,000 distinct API keys by
default and writes the shared request body to `request-body.json`. Run
PowerShell from this directory after starting the stack:

```powershell
./generate-targets.ps1
```

Run each requested rate for one minute and preserve the JSON report and raw
results:

```sh
for rate in 500 1000 1500 2000; do
  vegeta attack -targets=targets.txt -body=request-body.json \
    -rate="${rate}/s" -duration=60s \
    -timeout=10s > "results-${rate}.bin"
  vegeta report -type=json "results-${rate}.bin" > "report-${rate}.json"
  vegeta report "results-${rate}.bin"
done
```

The report includes request count, actual throughput, error rate, latency
percentiles, maximum latency, and status-code distribution. Count successful
responses from 2xx status codes and rejections from status `429` in the
`status_codes` object in each JSON report. `Success` in Vegeta is its success
ratio; include the HTTP status breakdown so allowed `202` responses and expected
rate-limit `429` responses are distinguishable. Use a fresh result file per
rate.

Record the host model, CPU and memory, Docker resource limits, Vegeta version,
target rate, duration, and report filename alongside each run. Do not infer
results from a target rate or compare runs from different environments as if
they were equivalent.

Prometheus and Grafana are available with the Compose stack at ports 9090 and
3000. Use the provisioned **Distributed API Rate Limiter** dashboard to observe
allowed/blocked traffic and latency during a run. Prometheus scrapes at
five-second intervals, so very short tests may not provide enough samples for
stable dashboard percentiles; the Vegeta report is the source for each attack's
latency percentiles.
