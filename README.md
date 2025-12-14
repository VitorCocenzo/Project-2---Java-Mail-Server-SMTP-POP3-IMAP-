# Java Mail Server (SMTP / POP3 / IMAP)

This project implements a **Mail Server in Java** using raw sockets, supporting the three core email protocols: **SMTP**, **POP3**, and **IMAP4rev1**. It is designed to run in a **Docker-based simulated network** with multiple domains and DNS resolution, and is compatible with **Mozilla Thunderbird** as a client.

---

## Overview

The server acts as:

* **MTA (Mail Transfer Agent)** for inter-domain email forwarding (SMTP)
* **MDA / MAA (Mail Delivery & Access Agent)** for local storage and retrieval (POP3 & IMAP)

The system simulates **three independent domains**, each with its own Mail Server and DNS server:

| Domain             | Mail Server             | Network Range |
| ------------------ | ----------------------- | ------------- |
| uliege.be          | mail.uliege.be          | 10.0.1.0/24   |
| gembloux.uliege.be | mail.gembloux.uliege.be | 10.0.2.0/24   |
| info.uliege.be     | mail.info.uliege.be     | 10.0.3.0/24   |

All domains can exchange emails through SMTP with DNS-based resolution.

---

## Features

* SMTP email sending and inter-domain forwarding
* POP3 mailbox retrieval and deletion
* IMAP4rev1 mailbox synchronization (Thunderbird compatible)
* DNS-based mail server discovery (via MX records)
* Persistent mail storage with shared POP3 / IMAP access
* Concurrent connection handling using a **thread pool**

---

## Network & DNS

* Environment is fully deployed using **Docker Compose**
* Each domain has its own DNS server
* Subdomain DNS servers forward unresolved queries to `uliege.be`
* `mail.uliege.be` acts as a **relay** for subdomains

Example DNS records:

```
uliege.be.           IN MX 10 mail.uliege.be.
mail.uliege.be.      IN A  10.0.1.10
```

---

## Running the Project

### Requirements

* Java **17**
* Docker & Docker Compose

### Project Structure

```
.
├── docker-compose.yml
└── MailServer/
    ├── MailServer.java
    └── *.java
```

⚠️ All Java files **must be in the same directory** and **no packages** are allowed.

### Launch

From the directory containing `docker-compose.yml`:

```
docker compose up
```

Each container runs:

```
java MailServer <domain> <maxThreads>
```

* `domain`: e.g. `uliege.be`
* `maxThreads`: maximum concurrent connections

---

## Protocol Support

### SMTP (Port 25)

Used for sending and forwarding emails.

**Supported commands:**

* HELO
* MAIL FROM
* RCPT TO
* DATA
* QUIT

**Supported status codes:**

* 220, 250, 354, 421, 501, 550, 553

**Routing logic:**

* Local delivery for same-domain users
* Forwarding to known domains
* DNS lookup (MX record) for unknown domains

DNS resolution may rely on the system resolver (`dig`). Implementing a custom DNS client (UDP) is optional and rewarded.

---

### POP3 (Port 110)

Used for retrieving and deleting emails.

**Session states:**

* Authentication
* Transaction
* Update

**Supported commands:**

* USER
* PASS
* STAT
* LIST
* RETR
* DELE
* QUIT

Responses start with `+OK` or `-ERR`.

---

### IMAP4rev1 (Port 143)

Used for mailbox synchronization and multi-client access.

**Required mailbox:**

* INBOX

**Supported commands (minimum Thunderbird compatibility):**

Session & auth:

* CAPABILITY
* NOOP
* LOGIN
* LOGOUT

Mailbox management:

* LIST
* LSUB
* SELECT

Message handling:

* UID FETCH
* UID STORE
* UID COPY
* EXPUNGE
* CLOSE

Each command uses a **tag**, and responses must echo the same tag with `OK`, `NO`, or `BAD`.

---

## Users & Authentication

Authentication is based on a **predefined user list**.

* All users use the password: `password`
* Each server authenticates **only users from its own domain**

Users:

* [dcd@gembloux.uliege.be](mailto:dcd@gembloux.uliege.be)
* [vj@gembloux.uliege.be](mailto:vj@gembloux.uliege.be)
* [dcd@info.uliege.be](mailto:dcd@info.uliege.be)
* [vj@info.uliege.be](mailto:vj@info.uliege.be)
* [dcd@uliege.be](mailto:dcd@uliege.be)
* [vj@uliege.be](mailto:vj@uliege.be)

---

## Mail Storage

Storage format is implementation-defined, but must support:

* Persistent mailboxes shared by POP3 and IMAP
* Unique, persistent **UID** per message
* Message flags:

  * \Seen
  * \Answered
  * \Flagged
  * \Deleted
* Stable **UIDVALIDITY** per mailbox

The POP3 mailbox corresponds to the IMAP **INBOX**.

---

## Concurrency Model

To prevent resource exhaustion and DoS-style overloads:

* The server uses a **fixed-size thread pool**
* Maximum concurrency is defined by `maxThreads`
* Recommended implementation: `Executors.newFixedThreadPool()`

---

## Report (Academic Requirement)

A separate **PDF report (≤ 6 pages)** must describe:

* Software architecture
* SMTP & DNS forwarding flow (empty-cache scenario)
* Thread synchronization strategy
* Known limitations
* Possible improvements

---

## Constraints & Guidelines

* Java 17 only
* Allowed packages: `java.lang`, `java.io`, `java.net`, `java.util`, `java.awt`, `javax.imageio`
* Main class must be named **MailServer**
* No Java packages or subdirectories
* Program must terminate cleanly with **CTRL+C**
* No ShutdownHooks

---

## Academic Integrity

Plagiarism results in **0/20** and may trigger an oral examination.

* Sharing source code with other students is forbidden
* External sources must be clearly cited (and do not earn points)

---

## Testing

* Use **Mozilla Thunderbird** as the mail client
* For full multi-domain testing, use Thunderbird inside Docker containers attached to the same virtual network

---

Good luck, and happy hacking.
