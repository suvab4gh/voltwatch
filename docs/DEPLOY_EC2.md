# Deploying VoltWatch on one AWS EC2 instance

Result: `https://<ip-with-dashes>.sslip.io` shows the dashboard, with a real HTTPS certificate.
One small Linux server runs Docker Compose with three containers: PostgreSQL, the Spring Boot api
and Caddy (the HTTPS front door).

> **Cost.** The account is on the AWS free plan (credits, no surprise bill: when the credits run
> out the account stops unless it is upgraded). Everything below is paid from the credits:
> a t4g.micro (about 6 USD/month), the 16 GB disk (about 2 USD/month) and the public IPv4
> address (about 3.6 USD/month). Stop the instance when you are not demoing; the Elastic IP is
> still billed while stopped.

## 1. Create the server

Done with the AWS CLI (`aws login --profile voltwatch` first). The same can be clicked in the
EC2 console.

- Region: the one the free-plan project allows (here `ap-southeast-2`, Sydney).
- Image: Ubuntu Server 24.04 LTS, **arm64** (t4g is an ARM Graviton CPU; the Docker images used
  here all exist for ARM).
- Type: **t4g.micro** (2 vCPU, 1 GB RAM), 16 GB gp3 disk, IMDSv2 required.
- Key pair: ed25519, the `.pem` file kept outside the project folder, never committed.
- Security group `voltwatch-web`, three inbound rules:
  - 22 (SSH) from **my IP only**
  - 80 and 443 from anywhere (Caddy needs 80 to prove it owns the name and to redirect to HTTPS)

  8080 and 5432 are **not** opened: the api and the database are only reachable through Caddy and
  the private Docker network.
- An **Elastic IP** attached, so the address (and the certificate name) survive a stop and start.

User data (runs once on first boot) adds 2 GB of swap and installs Docker, because 1 GB of RAM is
not enough for Java + PostgreSQL + a Maven build:

```bash
#!/bin/bash
fallocate -l 2G /swapfile && chmod 600 /swapfile && mkswap /swapfile && swapon /swapfile
echo '/swapfile none swap sw 0 0' >> /etc/fstab
curl -fsSL https://get.docker.com | sh
usermod -aG docker ubuntu
```

## 2. Code and secrets

```bash
# from the laptop: send the committed code (nothing that is git-ignored)
git archive --format=tar HEAD | ssh -i voltwatch-ec2.pem ubuntu@<ip> 'mkdir -p voltwatch && tar -x -C voltwatch'
```

(Once the repo is on GitHub, `git clone` on the server works just as well.)

On the server, create `voltwatch/.env` with random values, readable only by its owner:

```bash
cd voltwatch
umask 077
printf "DB_PASSWORD=%s\nVOLTWATCH_API_KEY=%s\nDOMAIN=<ip-with-dashes>.sslip.io\n" \
  "$(openssl rand -hex 24)" "$(openssl rand -hex 24)" > .env
```

`sslip.io` is a free DNS name that points `54-66-146-199.sslip.io` to `54.66.146.199`, so no
domain has to be bought. Caddy uses that name to get a Let's Encrypt certificate.

## 3. Start it

```bash
docker compose -f docker-compose.yml -f docker-compose.prod.yml up -d --build
docker compose -f docker-compose.yml -f docker-compose.prod.yml ps
curl https://<ip-with-dashes>.sslip.io/actuator/health     # {"status":"UP"}
```

`docker-compose.prod.yml` only adds Caddy and a smaller Java heap; the laptop keeps using the
plain `docker compose up`.

## 4. Update after a change

```bash
# laptop
git archive --format=tar HEAD | ssh -i voltwatch-ec2.pem ubuntu@<ip> 'tar -x -C voltwatch'
# server
cd voltwatch && docker compose -f docker-compose.yml -f docker-compose.prod.yml up -d --build
```

## 5. Things to look after

- **Backups:** `docker compose exec db pg_dump -U voltwatch voltwatch | gzip > backup.sql.gz`,
  then copy the file to the laptop. Real readings cannot be made again.
- **Secrets:** `.env` lives only on the server (and in a private copy on the laptop). If the API
  key leaks, change it in `.env`, restart, and flash the new key into every ESP32.
- **Login:** `aws login` sessions last 12 hours; run it again when the CLI says the token expired.
- **SSH from a new network:** the security group only allows the IP it was created from. Update
  rule 22 when your home IP changes.
- **Updates:** `sudo apt update && sudo apt upgrade` now and then.

## 6. Stop / clean up

```bash
docker compose -f docker-compose.yml -f docker-compose.prod.yml down      # keeps the data
docker compose -f docker-compose.yml -f docker-compose.prod.yml down -v   # deletes the data
```

To stop paying completely: terminate the instance, then **release the Elastic IP** (an unattached
Elastic IP is still billed).

## Known limits

- One server, one database, no automatic backups or failover.
- Readings grow by about 43,000 rows a day per device; old readings are not deleted yet.
