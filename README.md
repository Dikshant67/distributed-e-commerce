# Distributed E-Commerce Microservices Platform

A scalable, event-driven distributed e-commerce backend built with **Java 21**, **Spring Boot**, **Spring Cloud**, **Apache Kafka (KRaft)**, **Redis**, and **MySQL**.  
The platform demonstrates production-grade distributed systems patterns including an **API Gateway with JWT RBAC**, **Service Discovery (Eureka)**, **Cache-Aside + Event-Driven Cache Invalidation**, **Transactional Outbox Pattern**, **Pessimistic-Locked Inventory Reservations**, **Razorpay Webhook Saga Orchestration**, and **Distributed Tracing with Zipkin**.

---

## Table of Contents

- [Tech Stack](#tech-stack)
- [System Architecture](#system-architecture)
- [Microservices Overview](#microservices-overview)
- [Core Functional Flows](#core-functional-flows)
  - [1. API Gateway, Authentication & RBAC Flow](#1-api-gateway-authentication--rbac-flow)
  - [2. Product Catalog, Redis Caching & Kafka Invalidation](#2-product-catalog-redis-caching--kafka-invalidation)
  - [3. Order Placement & Transactional Outbox Flow](#3-order-placement--transactional-outbox-flow)
  - [4. Inventory Concurrency Control & Reservation State Machine](#4-inventory-concurrency-control--reservation-state-machine)
  - [5. Payment Processing, Razorpay Webhooks & Saga Compensation](#5-payment-processing-razorpay-webhooks--saga-compensation)
  - [6. Asynchronous Notification Pipeline (Email & SMS)](#6-asynchronous-notification-pipeline-email--sms)
- [Service-to-Service Communication Matrix](#service-to-service-communication-matrix)
- [Caching & Event-Driven Architecture](#caching--event-driven-architecture)
- [API Endpoints Reference](#api-endpoints-reference)
- [Local Setup & Running the Project](#local-setup--running-the-project)
- [Observability & Current Implementation Notes](#observability--current-implementation-notes)

---

## Tech Stack

| Category | Technologies |
| :--- | :--- |
| **Language & Runtime** | Java 21 |
| **Frameworks** | Spring Boot (`4.1.1` for domain services, `3.5.9` for `api-gatewayy`), Spring Cloud (`2025.1.3` / `2025.0.1`) |
| **Edge & Discovery** | Spring Cloud Gateway (WebFlux), Netflix Eureka Server & Client, Spring Cloud LoadBalancer |
| **Databases** | MySQL (Database-per-Service pattern via Spring Data JPA / Hibernate) |
| **Caching** | Redis `7.2-alpine` (Spring Cache + Lettuce connection pooling) |
| **Messaging / Streaming** | Apache Kafka `3.7` (KRaft mode — ZooKeeper-less) via Spring Kafka |
| **Security** | Spring Security, BCrypt, JJWT (`0.12.5`) HMAC-SHA JWT |
| **External Integrations** | Razorpay Java SDK (`1.4.4`), Twilio SMS API, Gmail SMTP (`JavaMailSender`) |
| **Observability** | Spring Boot Actuator, Micrometer / Zipkin (`http://localhost:9411/api/v2/spans`) |

---

## System Architecture

```mermaid
flowchart TB
    Client["Client Apps / Frontend / Postman"]

    subgraph Edge ["Edge & Service Discovery"]
        GW["API Gateway (:8080)<br/>• WebFlux Reactive Routing<br/>• JWT Validation & RBAC<br/>• Header Enrichment (X-User-Id, X-Role)"]
        Eureka["Eureka Server (:8761)<br/>• Dynamic Service Registry"]
    end

    subgraph CoreServices ["Domain Microservices"]
        US["User Service (:8086)<br/>• Registration & Login<br/>• BCrypt + JWT Issuance"]
        PS["Product Service (:8085)<br/>• Catalog & Categories<br/>• Image Upload & Serving<br/>• Redis Cache + Kafka Eviction"]
        IS["Inventory Service (:8081)<br/>• Stock Availability<br/>• Pessimistic-Lock Reservations<br/>• Commit / Release Lifecycle"]
        OS["Order Service (:8083)<br/>• Order Creation<br/>• Sync Stock Check<br/>• Transactional Outbox"]
        PAY["Payment Service (:8084)<br/>• Razorpay Order Creation<br/>• Webhook Signature Verification<br/>• Order/Inventory Saga Calls"]
        NS["Notification Service (:8082)<br/>• Email (Gmail SMTP)<br/>• SMS (Twilio API)"]
    end

    subgraph DataLayer ["Data Stores & Cache"]
        DB_U[("MySQL<br/>ecommerce_userdb")]
        DB_P[("MySQL<br/>ecommerce_productdb")]
        DB_I[("MySQL<br/>inventory_db")]
        DB_O[("MySQL<br/>order_db")]
        DB_PAY[("MySQL<br/>payment-db")]
        Redis[("Redis (:6379)<br/>• productCache (30m TTL)<br/>• categoryCache (2h TTL)")]
    end

    subgraph KafkaCluster ["Apache Kafka KRaft (:9092)"]
        T_ORDER[["order-event<br/>(3 Partitions)"]]
        T_CACHE[["product-cache-event"]]
        T_NOTIF[["Notification-topic"]]
    end

    subgraph External ["External Providers & Observability"]
        RZP["Razorpay Gateway"]
        TW["Twilio SMS"]
        SMTP["Gmail SMTP"]
        Zipkin["Zipkin Tracing (:9411)"]
    end

    %% Client & Discovery
    Client -->|HTTP REST| GW
    GW <-->|Service Lookup| Eureka
    CoreServices -.->|Register & Heartbeat| Eureka

    %% Gateway Routes
    GW -->|/user/**| US
    GW -->|/api/products/**<br/>/api/categories/**| PS
    GW -->|/api/inventory/**| IS
    GW -->|/api/order/**| OS
    GW -->|/api/payments/**| PAY

    %% Persistence & Cache
    US --- DB_U
    PS --- DB_P
    PS <-->|Cache-Aside / Evict| Redis
    IS --- DB_I
    OS --- DB_O
    PAY --- DB_PAY

    %% Sync REST S2S
    OS -.->|Sync REST: Check Stock| IS
    PAY -.->|Sync REST: Confirm / Fail| OS
    PAY -.->|Sync REST: Commit / Rollback| IS

    %% Async Kafka Events
    OS -->|OutboxPublisher| T_ORDER
    T_ORDER -->|OrderEventConsumer| IS

    PS -->|ProductEventPublisher| T_CACHE
    T_CACHE -->|ProductCacheEventListener| PS

    T_NOTIF -->|NotificationConsumer| NS

    %% External APIs
    PAY <-->|Create Order & Webhooks| RZP
    NS -->|Send SMS| TW
    NS -->|Send Email| SMTP

    %% Tracing
    GW -.->|100% Sampling| Zipkin
    CoreServices -.->|100% Sampling| Zipkin
```

---

## Microservices Overview

| Service Directory | Port | Database | Core Responsibilities | Key Architectural Patterns |
| :--- | :--- | :--- | :--- | :--- |
| **`eureka-server`** | `8761` | — | Central service registry enabling dynamic discovery and client-side load balancing | Service Discovery (Netflix Eureka) |
| **`api-gatewayy`** | `8080` | — | Single entry point, path routing, JWT verification, role-based access control, request logging | API Gateway, Reactive WebFlux Filters, RBAC |
| **`user-service`** | `8086` | `ecommerce_userdb` | User registration, credential verification, profile lookup, JWT generation | Stateless Spring Security, BCrypt, DTO Mapping |
| **`product-service`** | `8085` | `ecommerce_productdb` | Product & category CRUD, keyword search, advanced filtering, local image storage & serving | Cache-Aside (Redis), Kafka Cache Invalidation, Scheduled Cache Refresh |
| **`inventory-service`** | `8081` | `inventory_db` | SKU stock tracking, reservation creation, commit & release lifecycle | Pessimistic Write Locking (`FOR UPDATE`), Idempotent Reservation State Machine |
| **`order-service`** | `8083` | `order_db` | Order placement, synchronous inventory validation, reliable event publishing | Transactional Outbox Pattern, Scheduled Poller (`OutboxPublisher`) |
| **`payment-service`** | `8084` | `payment-db` | Payment record tracking, Razorpay order integration, webhook signature verification | Gateway Adapter (`PaymentGateway`), Webhook Saga Orchestrator |
| **`notification-service`** | `8082` | — | Asynchronous Email and SMS delivery | Event-Driven Consumer (Kafka + SMTP + Twilio) |

---

## Core Functional Flows

### 1. API Gateway, Authentication & RBAC Flow

All external traffic enters through `api-gatewayy` on port `8080`, which discovers downstream instances via Eureka (`lb://<SERVICE-NAME>`).

```mermaid
sequenceDiagram
    autonumber
    actor Client
    participant GW as API Gateway (:8080)
    participant US as User Service (:8086)
    participant Downstream as Target Service

    %% Login Flow
    rect rgb(240, 248, 255)
    Note over Client,US: Public Auth Flow (Registration & Login)
    Client->>GW: POST /user/api/v1/users/login {email, password}
    GW->>GW: CustomGlobalFilter logs request URI
    Note over GW: StripPrefix=1 strips "/user"<br/>CustomRouteFilter adds X-Route-Header
    GW->>US: POST /api/v1/users/login
    US->>US: Verify BCrypt password hash<br/>Generate signed JWT (subject=userId, email, roles)
    US-->>GW: 200 OK {token, user details}
    GW-->>Client: JWT Response
    end

    %% Protected Request Flow
    rect rgb(245, 255, 245)
    Note over Client,Downstream: Protected Route Flow (When jwt-filter.enabled=true)
    Client->>GW: POST /api/order (Authorization: Bearer <jwt>)
    GW->>GW: JwtGatewayFilter checks PUBLIC_URLS
    GW->>GW: Validate JWT signature via JwtUtil
    GW->>GW: Check ROLE_API_PERMISSIONS (e.g., ROLE_USER -> POST /api/order)
    alt Invalid Token or Unauthorized Role
        GW-->>Client: 401 Unauthorized / 403 Forbidden
    else Authorized
        GW->>GW: Mutate request headers:<br/>X-User-Id, X-Role, X-Route-Header
        GW->>Downstream: Forward enriched request via lb://ORDER-SERVICE
        Downstream-->>GW: Service Response
        GW-->>Client: Final Response
    end
    end
```

**Key Security Details:**
- **Public Endpoints:** `/api/v1/users/register` and `/api/v1/users/login` bypass JWT checks.
- **Role-Based Access Control (RBAC):** `JwtGatewayFilter` enforces method- and path-level permissions for `ROLE_ADMIN` and `ROLE_USER`.
- **Feature Flag:** Controlled by `app.security.jwt-filter.enabled` in `api-gatewayy/src/main/resources/application.properties` (currently `false` for frictionless local testing; set to `true` to enforce gateway JWT validation).
- **User Service Internal Security:** `user-service` also validates bearer tokens on protected endpoints (e.g., `GET /api/v1/users/{id}`) via `JwtAuthenticationFilter`.

---

### 2. Product Catalog, Redis Caching & Kafka Invalidation

`product-service` accelerates product lookups using **Redis Cache-Aside**, keeps data fresh across replicas via **Kafka-based cache invalidation**, and supports scheduled cache warming.

```mermaid
sequenceDiagram
    autonumber
    actor Client
    participant PS as Product Service (:8085)
    participant Redis as Redis (:6379)
    participant DB as MySQL (ecommerce_productdb)
    participant Kafka as Kafka (product-cache-event)

    %% Read Flow
    rect rgb(240, 248, 255)
    Note over Client,DB: Read Path (Cache-Aside Pattern)
    Client->>PS: GET /api/products/{id}
    PS->>Redis: Lookup "product-service::productCache::{id}"
    alt Cache Hit
        Redis-->>PS: Serialized ProductDto JSON
        PS-->>Client: 200 OK (Fast In-Memory Hit)
    else Cache Miss
        Redis-->>PS: null
        PS->>DB: SELECT * FROM product WHERE id = {id}
        DB-->>PS: Product Entity
        PS->>Redis: Store ProductDto (TTL: 30 minutes)
        PS-->>Client: 200 OK (Populated Cache)
    end
    end

    %% Write & Invalidation Flow
    rect rgb(255, 245, 245)
    Note over Client,Kafka: Write Path (Event-Driven Cache Invalidation)
    Client->>PS: PUT /api/products/{id} {updated fields}
    PS->>DB: UPDATE product SET ... WHERE id = {id}
    DB-->>PS: Saved Entity
    PS->>Kafka: ProductEventPublisher -> ("PRODUCT_UPDATED", id)
    PS-->>Client: 200 OK (Updated ProductDto)

    Kafka-->>PS: ProductCacheEventListener (group: product-cache-invalidation)
    PS->>Redis: Evict productCache(id) & clear productPageCache
    end
```

**Additional Product Service Capabilities:**
- **Scheduled Refresh:** `RefreshScheduler` runs every `60,000 ms` (`@Scheduled(fixedDelay = 60000)`) calling `ProductCacheRefreshService.refreshProductCache(...)` to proactively refresh or evict cache entries from MySQL.
- **Image Management:** Images uploaded via `POST /api/products/{id}/upload-image` (max 2 MB) are persisted to disk (`upload/products/<uuid>.jpeg`) and served directly via `GET /products/images/{fileName}`.
- **Search & Filtering:** Supports pagination, sorting, keyword search (`/search`), price/category filtering (`/filter`, `/advancefilter`).

---

### 3. Order Placement & Transactional Outbox Flow

To prevent dual-write failures (e.g., saving an order in MySQL while Kafka is down), `order-service` writes both the order and an outbox record inside a **single ACID database transaction**, then relies on an asynchronous background poller to publish to Kafka.

```mermaid
sequenceDiagram
    autonumber
    actor Customer
    participant OS as Order Service (:8083)
    participant IS as Inventory Service (:8081)
    participant ODB as MySQL (order_db)
    participant Poller as OutboxPublisher (@Scheduled)
    participant Kafka as Kafka (order-event)

    Customer->>OS: POST /api/order {skuCode, quantity, price}
    
    %% Sync Stock Check
    OS->>IS: GET /api/inventory/{skuCode} (InventoryRestClient)
    alt Inventory 404 or Service Down
        IS-->>OS: 404 / ResourceAccessException
        OS-->>Customer: InventoryProductNotFoundException / ServiceUnavailable
    else Stock Returned
        IS-->>OS: InventoryResponse {skuCode, inStock, quantity}
    end

    alt !inventory.isInStock()
        OS-->>Customer: Error (Product is out of stock)
    else In Stock
        rect rgb(255, 250, 240)
        Note over OS,ODB: Single Local ACID Transaction (@Transactional)
        OS->>ODB: INSERT INTO orders (order_number=UUID, status="CREATED", ...)
        OS->>ODB: INSERT INTO outbox_events (id=UUID, aggregate_id=orderId,<br/>event_type="ORDER_PLACED", status=PENDING, payload=JSON)
        ODB-->>OS: Commit Success
        end
        OS-->>Customer: 201 Created {orderNumber, orderStatus: "CREATED"}
    end

    %% Background Outbox Poller
    rect rgb(240, 245, 255)
    Note over Poller,Kafka: Asynchronous Outbox Relay (Every 5000 ms)
    loop @Scheduled(fixedDelay = 5000)
        Poller->>ODB: findTop100ByStatusOrderByCreatedAtAsc(PENDING)
        ODB-->>Poller: Pending OutboxEvents
        Poller->>Kafka: kafkaTemplate.send("order-event", aggregateId, payload)
        Kafka-->>Poller: Broker Ack (whenComplete)
        Poller->>ODB: UPDATE outbox_events SET status=PUBLISHED, published_at=NOW()
    end
    end
```

---

### 4. Inventory Concurrency Control & Reservation State Machine

`inventory-service` prevents concurrent overselling using **database-level pessimistic write locks (`LockModeType.PESSIMISTIC_WRITE`)** and manages stock through a strict **Reservation State Machine**.

```mermaid
stateDiagram-v2
    [*] --> RESERVED : POST /api/inventory/reservations<br/>(Locks SKU row, deducts stock, saves reservation)
    RESERVED --> COMMITTED : POST /api/inventory/reservations/{orderId}/commit<br/>(Locks reservation row, marks final)
    RESERVED --> RELEASED : POST /api/inventory/reservations/{orderId}/release<br/>(Locks reservation & SKU rows, restores stock)
    COMMITTED --> [*]
    RELEASED --> [*]
```

```mermaid
sequenceDiagram
    autonumber
    participant Caller as Order / Payment Caller
    participant IC as InventoryController (:8081)
    participant IS as InventoryService
    participant DB as MySQL (inventory_db)

    Caller->>IC: POST /api/inventory/reservations {orderId, skuCode, quantity}
    IC->>IS: reserveInventory(request)
    
    IS->>DB: findByOrderId(orderId)
    alt Existing Reservation Found
        IS->>IS: Validate SKU & quantity match (else 409 CONFLICT)
        Note over IS: If RESERVED or COMMITTED -> Idempotent return 200 OK<br/>If RELEASED -> 409 CONFLICT
    else New Reservation
        IS->>DB: findBySkuCodeForUpdate(skuCode) [SELECT ... FOR UPDATE]
        DB-->>IS: Locked Inventory Row
        IS->>DB: Recheck findByOrderId(orderId) under lock
        alt availableQuantity < requestedQuantity
            IS-->>Caller: 409 CONFLICT (Insufficient stock)
        else Sufficient Stock
            IS->>DB: UPDATE inventory SET quantity = quantity - requestedQuantity
            IS->>DB: INSERT INTO inventory_reservations (order_id, status=RESERVED)
            DB-->>IS: Commit & Release Lock
            IS-->>Caller: 200 OK {message, orderId}
        end
    end
```

**Concurrency & Idempotency Guarantees:**
- **Double-Checked Idempotency:** Duplicate reservation calls with the same `orderId`, `skuCode`, and `quantity` safely return success without double-deducting stock. Mismatched details return `409 Conflict`.
- **Pessimistic Row Locking:** Both `InventoryRepository.findBySkuCodeForUpdate` and `InventoryReservationRepository.findByOrderIdForUpdate` serialize concurrent transactions on the same SKU or Order ID.

---

### 5. Payment Processing, Razorpay Webhooks & Saga Compensation

`payment-service` integrates with **Razorpay** to create gateway orders and handles asynchronous payment outcomes via signed webhooks to coordinate downstream order and inventory state.

```mermaid
sequenceDiagram
    autonumber
    actor Customer
    participant PS as Payment Service (:8084)
    participant PDB as MySQL (payment-db)
    participant RZP as Razorpay API
    participant WH as WebhookController
    participant OS as Order Service (:8083)
    participant IS as Inventory Service (:8081)

    %% Create Payment
    Customer->>PS: POST /api/payments {orderId, amount, paymentMethod}
    PS->>PDB: Save Payment (status=PENDING, transactionId=generated)
    PDB-->>PS: Saved Payment
    PS-->>Customer: 201 Created {PaymentResponse}

    Note over Customer,RZP: RazorpayPaymentGateway.createOrder() creates INR order<br/>Customer completes checkout in Razorpay UI

    %% Webhook Flow
    rect rgb(255, 245, 245)
    Note over RZP,IS: Asynchronous Webhook & Saga Orchestration
    RZP->>WH: POST /api/payment/webhook/razorpay<br/>Header: X-Razorpay-Signature
    WH->>WH: Verify HMAC signature using razorpay.webhook-secret
    
    alt event == "payment.captured"
        WH->>PDB: Lookup Payment by transactionId (razorpayOrderId)<br/>Set status=SUCCESS, gatewayPaymentId
        WH->>OS: POST /api/order/{orderId}/confirm
        WH->>IS: POST /api/inventory/{orderId}/commit
    else event == "payment.failed"
        WH->>PDB: Lookup Payment by transactionId<br/>Set status=FAILED
        WH->>IS: POST /api/inventory/{orderId}/rollback
        WH->>OS: POST /api/order/{orderId}/fail
    end
    WH-->>RZP: 200 OK
    end
```

---

### 6. Asynchronous Notification Pipeline (Email & SMS)

Notification dispatch is completely decoupled from synchronous user requests via Kafka.

```mermaid
flowchart LR
    Prod["Event Producers<br/>(Order / Payment Services)"] -->|Publish NotificationEvent| Topic[("Kafka Topic:<br/>Notification-topic")]
    
    subgraph NS ["Notification Service (:8082)"]
        Cons["NotificationConsumer<br/>(group: notification-group)"]
        Email["EmailService<br/>(JavaMailSender)"]
        Sms["SmsService<br/>(Twilio SDK)"]
    end

    Topic --> Cons
    Cons -->|"type == 'EMAIL'"| Email
    Cons -->|"type == 'SMS'"| Sms

    Email -->|STARTTLS :587| Gmail["Gmail SMTP Server"]
    Sms -->|Twilio REST API| Twilio["Twilio SMS Gateway"]
```

---

## Service-to-Service Communication Matrix

| Source | Target | Pattern | Protocol / Mechanism | Purpose |
| :--- | :--- | :--- | :--- | :--- |
| **API Gateway** | **Eureka Server** | Service Discovery | HTTP (`:8761/eureka`) | Resolves logical service IDs (`lb://...`) to live host/port instances |
| **API Gateway** | **All Core Services** | Synchronous Proxy | HTTP / WebFlux + LoadBalancer | Routes requests, validates JWT (when enabled), injects `X-User-Id` & `X-Role` |
| **Order Service** | **Inventory Service** | Synchronous REST | `RestClient` (`:8081`) | Verifies stock via `GET /api/inventory/{skuCode}` before creating an order |
| **Order Service** | **Kafka (`order-event`)** | Async Event (Outbox) | `OutboxPublisher` -> Kafka | Reliably publishes `OrderPlacedEvent` partitioned by `orderId` |
| **Kafka (`order-event`)** | **Inventory Service** | Async Consumer | `OrderEventConsumer` | Consumes order placement events (`inventory-group`) |
| **Product Service** | **Product Service** | Async Self-Broadcast | Kafka (`product-cache-event`) | Evicts/clears Redis caches across all product-service replicas on write |
| **Payment Service** | **Order Service** | Synchronous REST | `OrderRestClient` | Confirms or fails an order upon Razorpay webhook notification |
| **Payment Service** | **Inventory Service** | Synchronous REST | `InventoryRestClient` | Commits or rolls back reserved inventory upon Razorpay webhook notification |
| **Producers** | **Notification Service** | Async Event | Kafka (`Notification-topic`) | Triggers outbound Email or SMS notifications |
| **All Services** | **Zipkin** | Telemetry Push | HTTP (`:9411/api/v2/spans`) | Exports 100% sampled distributed traces |

---

## Caching & Event-Driven Architecture

### Redis Caching Strategy (`product-service`)
- **Pattern:** Cache-Aside (`@Cacheable(value = "productCache", key = "#id")`).
- **Cache Prefix:** `product-service::` (null values disabled).
- **TTLs:**
  - `productCache`: **30 minutes**
  - `categoryCache`: **2 hours**
- **Serialization:** `GenericJacksonJsonRedisSerializer` with `BasicPolymorphicTypeValidator` scoped to `com.ecommerce.product.*`.
- **Connection Pool (Lettuce):** `max-active: 20`, `max-idle: 10`, `min-idle: 5`, `timeout: 5s`.
- **Invalidation:** Handled asynchronously by `ProductCacheEventListener`:
  - `PRODUCT_CREATED` → Clears `productPageCache`
  - `PRODUCT_UPDATED` → Evicts `productCache` by `productId` and clears `productPageCache`
  - `PRODUCT_DELETED` → Consumes `PRODUCT_DELETED` (handler hook present)

### Kafka Topics Summary

| Topic Name | Partitions / Replicas | Event Payload Schema | Consumer Group(s) |
| :--- | :--- | :--- | :--- |
| `order-event` | 3 partitions / 1 replica | `OrderPlacedEvent` (`eventId`, `orderId`, `skuCode`, `quantity`, `eventTime`) | `inventory-group` |
| `product-cache-event` | Auto-created default | `ProductCacheEvent` (`eventType`, `productId`) | `product-cache-invalidation` |
| `Notification-topic` | Auto-created default | `NotificationEvent` (`email`, `subject`, `message`, `type`, `mobile`) | `notification-group` |

---

## API Endpoints Reference

> When routing through the API Gateway (`http://localhost:8080`), note that `user-service` uses a `/user/**` prefix with `StripPrefix=1`.

### User Service (`:8086` | Gateway: `/user/**`)
| Method | Path (Direct) | Gateway Path | Description |
| :--- | :--- | :--- | :--- |
| `POST` | `/api/v1/users/register` | `/user/api/v1/users/register` | Register a new user account |
| `POST` | `/api/v1/users/login` | `/user/api/v1/users/login` | Authenticate credentials and issue JWT |
| `GET` | `/api/v1/users/{id}` | `/user/api/v1/users/{id}` | Fetch user profile by ID (requires JWT) |

### Product & Category Service (`:8085` | Gateway: `/api/products/**`, `/api/categories/**`)
| Method | Path | Description |
| :--- | :--- | :--- |
| `POST` | `/api/products` | Create a product (publishes `PRODUCT_CREATED`) |
| `PUT` | `/api/products/{id}` | Update a product (publishes `PRODUCT_UPDATED`) |
| `DELETE` | `/api/products/{id}` | Delete a product (publishes `PRODUCT_DELETED`) |
| `GET` | `/api/products/{id}` | Get product by ID (Redis `@Cacheable`) |
| `GET` | `/api/products` | Paginated & sorted product list (`page`, `size`, `sortBy`, `sortDirection`) |
| `GET` | `/api/products/search` | Search products by `keyword` |
| `GET` | `/api/products/filter` | Filter by `categoryId`, `minPrice`, `maxPrice` |
| `GET` | `/api/products/advancefilter` | Combined multi-criteria filter + sorting |
| `POST` | `/api/products/{id}/upload-image` | Upload product JPEG image (`multipart/form-data`, max 2 MB) |
| `GET` | `/products/images/{fileName}` | Serve uploaded product image file |
| `CRUD` | `/api/categories` | Create, update, delete, list, and fetch categories (`/{id}`) |

### Inventory Service (`:8081` | Gateway: `/api/inventory/**`)
| Method | Path | Description |
| :--- | :--- | :--- |
| `GET` | `/api/inventory/{skuCode}` | Check stock availability and quantity for a SKU |
| `POST` | `/api/inventory` | Add initial inventory record for a SKU |
| `POST` | `/api/inventory/reservations` | Reserve stock for an `orderId`, `skuCode`, `quantity` (pessimistic lock + idempotent) |
| `POST` | `/api/inventory/reservations/{orderId}/commit` | Commit a `RESERVED` inventory record |
| `POST` | `/api/inventory/reservations/{orderId}/release` | Release a `RESERVED` record and restore stock |

### Order Service (`:8083` | Gateway: `/api/order/**`)
| Method | Path | Description |
| :--- | :--- | :--- |
| `POST` | `/api/order` | Validate stock, save order + outbox event transactionally |

### Payment Service (`:8084` | Gateway: `/api/payments/**`)
| Method | Path | Description |
| :--- | :--- | :--- |
| `POST` | `/api/payments` | Create a payment record (`CARD`, `UPI`, `NET_BANKING`, `WALLET`, `COD`) |
| `GET` | `/api/payments/order/{orderId}` | Retrieve all payment records for an order |
| `PUT` | `/api/payments/{paymentId}/status` | Update payment status (`PENDING`, `SUCCESS`, `FAILED`, `CANCELLED`) |
| `POST` | `/api/payment/webhook/razorpay` | Razorpay webhook receiver (`X-Razorpay-Signature` verified) |

---

## Local Setup & Running the Project

### 1. Prerequisites
- **Java 21 JDK** & **Maven** (each service includes `./mvnw` / `mvnw.cmd`)
- **Docker & Docker Compose** (for Kafka KRaft + Redis)
- **MySQL 8+** running on `localhost:3306`
- **Zipkin** running on `localhost:9411` *(optional, for distributed trace visualization)*

### 2. Start Kafka & Redis
```bash
cd kafkainfra
docker-compose up -d
```
This spins up:
- **Kafka (KRaft)** on `localhost:9092`
- **Redis 7.2** on `localhost:6379` (with AOF persistence enabled)

### 3. Create MySQL Databases
Ensure the following databases exist in MySQL (`root` / `1234` by default in `application.properties` / `application.yml`; tables auto-update via `ddl-auto=update`):
```sql
CREATE DATABASE IF NOT EXISTS ecommerce_userdb;
CREATE DATABASE IF NOT EXISTS ecommerce_productdb;
CREATE DATABASE IF NOT EXISTS inventory_db;
CREATE DATABASE IF NOT EXISTS order_db;
CREATE DATABASE IF NOT EXISTS `payment-db`;
```

### 4. Configure Environment Variables
Set these environment variables for `notification-service` and `payment-service` before launching them:

```bash
# Notification Service (Email & Twilio SMS)
MAIL_USERNAME=your-gmail@gmail.com
MAIL_PASSWORD=your-gmail-app-password
TWILIO_SID=your-twilio-account-sid
TWILIO_TOKEN=your-twilio-auth-token
FROM_NUMBER=+1234567890

# Payment Service (Razorpay)
RAZORPAY_KEY=your-razorpay-key
RAZORPAY_SECRET=your-razorpay-secret
RAZORPAY_WEBHOOK_SECRET=your-razorpay-webhook-secret
```

### 5. Recommended Service Startup Order
Run each service from its own directory using `mvn spring-boot:run` (or `./mvnw spring-boot:run`):

1. **`eureka-server`** (`:8761`) — Wait until Eureka dashboard is up at `http://localhost:8761`
2. **`api-gatewayy`** (`:8080`)
3. **`user-service`** (`:8086`)
4. **`product-service`** (`:8085`)
5. **`inventory-service`** (`:8081`)
6. **`order-service`** (`:8083`)
7. **`payment-service`** (`:8084`)
8. **`notification-service`** (`:8082`)

---

## Observability & Current Implementation Notes

- **Distributed Tracing:** All services export `100%` of traces (`management.tracing.sampling.probability=1.0`) to Zipkin at `http://localhost:9411/api/v2/spans`.
- **Gateway JWT Filter Toggle:** `JwtGatewayFilter` is conditionally enabled via `app.security.jwt-filter.enabled` (`false` by default in `api-gatewayy/src/main/resources/application.properties`). Enable it when testing end-to-end RBAC enforcement.
- **Active Refactoring / Integration Alignment Notes (observed in codebase):**
  - **Inventory Event Consumer:** `inventory-service` has migrated to the pessimistic-locked reservation workflow (`InventoryReservation`). Inside `OrderEventConsumer`, `inventoryService.updateStock(orderPlacedEvent)` is currently commented out (`// TODO : UPDATE AS PER THE NEW CODE`) pending alignment with the new reservation APIs.
  - **Payment Webhook Downstream Endpoints:** `payment-service`'s `OrderRestClient` (`/api/order/{orderId}/confirm`, `/api/order/{orderId}/fail`) and `InventoryRestClient` (`/api/inventory/{orderId}/commit`, `/api/inventory/{orderId}/rollback` on `http://localhost:8081`) correspond to the saga orchestration hooks; note that `InventoryController` exposes `/api/inventory/reservations/{orderId}/commit` and `/api/inventory/reservations/{orderId}/release`, while `OrderController` currently exposes `POST /api/order`.
  - **Product Image Path:** `ProductServiceImpl.uploadImage` saves images under `<workdir>/upload/products`, matching `ImageServeController`.
  - **Cache Delete Hook:** `ProductCacheEventListener` logs/routes `PRODUCT_DELETED` events and has an empty handler block ready for deletion eviction logic.
