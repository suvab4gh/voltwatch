# Deploying VoltWatch on one AWS EC2 instance

Goal: a public URL like `http://<public-ip>:8080` that shows the dashboard. One small Linux server,
Docker Compose on it, the same `docker-compose.yml` as on the laptop.

> **Cost warning.** AWS free-tier rules change; check the current terms on the AWS website before you
> start. Create a **budget alert** (Billing -> Budgets, e.g. 1 USD) first, and **stop the instance**
> when you are not demoing. A stopped instance costs almost nothing; a running one is billed by the hour.

## 1. Create the server

1. AWS Console -> EC2 -> **Launch instance**.
2. Name `voltwatch`, image **Ubuntu Server 24.04 LTS**, type **t3.micro** (or t2.micro).
3. Key pair: create one, download the `.pem` file, keep it private (never commit it).
4. Network settings -> security group with exactly two inbound rules:
   - SSH, port 22, source **My IP** (only your laptop can log in)
   - Custom TCP, port 8080, source `0.0.0.0/0` (anyone can open the dashboard)

   PostgreSQL (5432) is **not** opened: it lives only on the private Docker network.
5. Storage: 15 GB gp3. Launch.

## 2. Log in and install Docker

```bash
ssh -i voltwatch.pem ubuntu@<public-ip>

# Docker's official convenience script, then let the ubuntu user run docker without sudo
curl -fsSL https://get.docker.com | sudo sh
sudo usermod -aG docker ubuntu
exit        # log out and in again so the group change applies
```

A micro instance has only 1 GB RAM; Java + PostgreSQL + a Maven build do not fit. Add 2 GB of swap:

```bash
sudo fallocate -l 2G /swapfile && sudo chmod 600 /swapfile
sudo mkswap /swapfile && sudo swapon /swapfile
echo '/swapfile none swap sw 0 0' | sudo tee -a /etc/fstab
```

## 3. Get the code and the secrets onto the server

```bash
git clone https://github.com/<your-user>/voltwatch.git
cd voltwatch
cp .env.example .env
nano .env        # set a strong DB_PASSWORD and a long random VOLTWATCH_API_KEY
```

Generate good values with `openssl rand -hex 24`.

## 4. Start it

```bash
docker compose up --build -d
docker compose ps                            # db should say (healthy), api should say Up
curl http://localhost:8080/actuator/health   # {"status":"UP"}
```

Open `http://<public-ip>:8080` in your browser.

To feed it data, run the simulator **on your laptop** pointed at the server:

```bash
python sim.py --url http://<public-ip>:8080 --key <your VOLTWATCH_API_KEY>
```

## 5. Update after a new push

```bash
cd voltwatch && git pull && docker compose up --build -d
```

(Later option: pull the image that CI already pushed to GitHub Container Registry instead of
building on the small server.)

## 6. Stop / clean up

```bash
docker compose down        # stops containers, keeps the database volume
docker compose down -v     # also deletes the data
```

Then stop (or terminate) the instance in the EC2 console.

## Known limits

- Plain HTTP on port 8080. For anything beyond a demo, put Nginx or Caddy in front with HTTPS.
- The public IP changes every time the instance is stopped and started (an Elastic IP fixes that,
  but costs money while the instance is stopped).
