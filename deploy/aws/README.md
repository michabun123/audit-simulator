# AWS demo deployment (single EC2, docker compose)

> Data First, Rules First, AI Only When Necessary — and rule #1: save the organization money.
> The cheapest honest demo of the whole stack: **one t3.xlarge** running exactly the local `docker-compose.yml`.

| | |
|---|---|
| Instance | `t3.xlarge` (4 vCPU, 16 GB), Amazon Linux 2023, 40 GB gp3 |
| Runs | PostgreSQL · MongoDB Atlas Local (`$vectorSearch`) · Ollama (`qwen2.5:3b`, `nomic-embed-text`) · backend · frontend |
| Exposed | **only port 8099 (UI), only to the owner's IP**; backend, databases and the model stay internal (closed-network style) |
| Cost | ≈ **$0.17/hour** while running (~$4/day) + ~$3/month for the disk; **stop it between demos** |
| Bootstrap | [`user-data.sh`](user-data.sh): installs Docker, clones this repo, starts the data stores and Ollama, pulls the models, builds and starts backend + frontend (~10–20 min) |

## Create

```powershell
aws ec2 create-security-group --group-name audit-sim-sg --description "Audit simulator demo - UI only, owner IP only" --vpc-id <default-vpc-id>
```
```powershell
aws ec2 authorize-security-group-ingress --group-id <sg-id> --protocol tcp --port 8099 --cidr <your-ip>/32
```
```powershell
aws ec2 run-instances --image-id <al2023-x86_64-ami> --instance-type t3.xlarge --security-group-ids <sg-id> --associate-public-ip-address --block-device-mappings "DeviceName=/dev/xvda,Ebs={VolumeSize=40,VolumeType=gp3}" --user-data file://deploy/aws/user-data.sh --tag-specifications "ResourceType=instance,Tags=[{Key=Name,Value=audit-simulator-demo},{Key=Project,Value=audit-simulator}]"
```
Open `http://<public-ip>:8099` from the allowed IP. Bootstrap progress (lines starting with `AUDITSIM`):
```powershell
aws ec2 get-console-output --instance-id <id> --latest --query Output --output text
```

## Stop / start (pay only while demoing)

```powershell
aws ec2 stop-instances --instance-ids <id>
```
```powershell
aws ec2 start-instances --instance-ids <id>
```
All containers restart automatically (`restart: unless-stopped`); data and models stay on the disk. The public IP changes after a stop/start.

## Your IP changed?

```powershell
aws ec2 authorize-security-group-ingress --group-id <sg-id> --protocol tcp --port 8099 --cidr <new-ip>/32
```

## Delete everything

```powershell
aws ec2 terminate-instances --instance-ids <id>
```
```powershell
aws ec2 delete-security-group --group-id <sg-id>
```
All resources are tagged `Project=audit-simulator`.

## Production (not this demo)
ECS/EKS for backend and frontend, RDS PostgreSQL, MongoDB Atlas (managed vector search), a GPU node (or vLLM) for the
model, private subnets, an internal load balancer, SSO in front of the UI — see the K8s manifests in [`../../k8s`](../../k8s).
