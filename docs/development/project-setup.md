
# HookFlow - Project Setup

## Technology Stack

- Java 21
- Spring Boot 4.2.x
- Maven
- Spring Web
- Spring Boot Validation
- Spring Boot Actuator

## Package Structure

Base package: com.hookflow

Feature packages:
- tenant
- endpoint
- event
- delivery
- outbox

Shared packages:
- config
- common

## Application Profiles

- dev: Local development
- test: Automated testing
- prod: Production deployment

## Running the Application

Start:

./mvnw spring-boot:run

Run tests:

./mvnw clean test

Build:

./mvnw clean package

## Health Check

GET /actuator/health

## Configuration

Application configuration is maintained through
application.yml and profile-specific YAML files.

Environment-specific values are supplied through
environment variables.

## Architecture Decisions

- Constructor injection is preferred.
- Spring Boot manages application beans.
- Feature-oriented package organization is used.
- Environment-specific configuration is externalized.
- Secrets must not be committed to Git.
