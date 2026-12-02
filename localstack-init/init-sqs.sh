#!/bin/bash
awslocal sqs create-queue --queue-name events-dlq
awslocal sqs create-queue --queue-name events-queue \
  --attributes '{"RedrivePolicy":"{\"deadLetterTargetArn\":\"arn:aws:sqs:us-east-1:000000000000:events-dlq\",\"maxReceiveCount\":\"3\"}"}'
