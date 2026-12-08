#!/bin/bash

set -e

BASE_URL="http://localhost"
ADMIN_EMAIL="admin@ticketera.local"
ADMIN_PASS="Admin123456!"

echo "=================================="
echo "Ticketera MVP Integration Test"
echo "=================================="
echo ""

# ======================
# 1. Test Authentication
# ======================
echo "[1] Testing Authentication (ms-identidad)"
echo "------"

# Register a test customer
echo "Registering test customer..."
CUSTOMER_EMAIL="customer@ticketera.local"
CUSTOMER_PASS="Customer123456!"

REGISTER_RESPONSE=$(curl -s -X POST "$BASE_URL:8001/auth/register" \
  -H "Content-Type: application/json" \
  -d "{
    \"email\": \"$CUSTOMER_EMAIL\",
    \"password\": \"$CUSTOMER_PASS\"
  }")

echo "Register Response: $REGISTER_RESPONSE"

# Extract customer ID or token if available
CUSTOMER_TOKEN=$(echo "$REGISTER_RESPONSE" | grep -o '"token":"[^"]*"' | head -1 | cut -d'"' -f4 || echo "")

if [ -z "$CUSTOMER_TOKEN" ]; then
  echo "✗ Failed to register customer"
  exit 1
fi

echo "✓ Customer registered with token (first 20 chars): ${CUSTOMER_TOKEN:0:20}..."

# Login as admin
echo ""
echo "Logging in as admin..."
LOGIN_RESPONSE=$(curl -s -X POST "$BASE_URL:8001/auth/login" \
  -H "Content-Type: application/json" \
  -d "{
    \"email\": \"$ADMIN_EMAIL\",
    \"password\": \"$ADMIN_PASS\"
  }")

echo "Login Response: $LOGIN_RESPONSE"

ADMIN_TOKEN=$(echo "$LOGIN_RESPONSE" | grep -o '"token":"[^"]*"' | head -1 | cut -d'"' -f4 || echo "")

if [ -z "$ADMIN_TOKEN" ]; then
  echo "✗ Failed to login as admin"
  exit 1
fi

echo "✓ Admin logged in"

echo ""
echo "=== Authentication Test Complete ==="
