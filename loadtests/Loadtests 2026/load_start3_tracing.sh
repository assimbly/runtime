#!/bin/bash

# Define the endpoint URL
url="https://development.dovetail.world/production/inbound_http/loadtests/start3"

# Number of requests to make (1 times results in 250k traces for Elastic)
num_requests=4

# Capture the start time in seconds since the epoch
start_time=$(date +%s)

# Your script logic goes here
printf "Start load test\n"

# Loop to make the requests
for i in $(seq 1 $num_requests)
do
  echo "Request: $i"
  curl -k -X GET -H "LoadTestRun: $i" "$url"
  printf "\n"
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