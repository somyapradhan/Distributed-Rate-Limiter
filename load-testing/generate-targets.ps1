param(
    [string]$BaseUrl = "http://localhost:8090",
    [int]$ClientCount = 1000,
    [string]$OutputPath = "targets.txt",
    [string]$BodyPath = "request-body.json"
)

$targets = [System.Collections.Generic.List[string]]::new()
for ($client = 1; $client -le $ClientCount; $client++) {
    $apiKey = "load-test-client-{0:D4}" -f $client
    $targets.Add("POST $BaseUrl/api/orders")
    $targets.Add("Content-Type: application/json")
    $targets.Add("X-API-Key: $apiKey")
    $targets.Add("")
}

[System.IO.File]::WriteAllLines($OutputPath, $targets)
[System.IO.File]::WriteAllText($BodyPath, '{"item":"load-test","quantity":1}')
Write-Host "Wrote $ClientCount client targets to $OutputPath and request body to $BodyPath"
