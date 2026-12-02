#!/bin/bash

# Define the endpoint URL

# Test URL
# url=https://development.dovetail.world/test/inbound_http/loadtests/start
# url="https://next.dovetail.world/test/inbound_http/loadtests/start"
# url=https://development.fluxygen.com/test/inbound_http/loadtests/start
url=https://next-app.fluxygen.com/test/inbound_http/loadtests/start

# Production URLS
# url="https://development.dovetail.world/production/inbound_http/loadtests/start"
# url="https://next.dovetail.world/production/inbound_http/loadtests/start"

# Number of requests to make (3=default)
num_requests=3

# Capture the start time in seconds since the epoch
start_time=$(date +%s)

# Your script logic goes here
printf "Start load test\n"

# Loop to make the requests
for i in $(seq 1 $num_requests)
do
  echo "Request: $i"
  echo ""
  curl -k -X GET -H "LoadTestRun: $i" "$url"
  sleep 1
done

# Capture the end time in seconds since the epoch
end_time=$(date +%s)

# Calculate the elapsed time
elapsed_time=$((end_time - start_time))

printf "\nEnd load test\n"
echo "Script started at: $(date -d @$start_time)"
echo "Script ended at: $(date -d @$end_time)"
echo "Elapsed time: $elapsed_time seconds"