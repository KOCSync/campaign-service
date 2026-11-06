# campaign-service

Vòng đời campaign + tuyển KOC + workspace hợp tác (CF1 → CF3 trong `CoreFlows-Flowchart.md`, State Machine 1–2).
Gộp recruitment vào đây vì BR-2.5 (số KOC accept ≤ `required_koc_qty`) cần transaction chung giữa `campaigns` và
`invitations`.

## Kiến trúc: Hexagonal, multi-module Gradle (giống identity-service)

| Module  | Nội dung |
|---------|----------|
| `core`  | Domain (`Campaign`, `Invitation`, `Workspace` + `Agreement`, `Task`, `Message`), use case (`port.in`), port outbound (`port.out`), service. **Pure Java** |
| `api`   | REST controllers, DTO, `GlobalExceptionHandler` (ProblemDetail), `SecurityConfig` (verify JWT của identity-service qua JWKS) |
| `infra` | JPA/PostgreSQL, `AuditableJpaEntity` + JPA auditing (4 cột base), `TransactionPort`, bản sao Liquibase changelog (chạy local) |
| `apps`  | Spring Boot entrypoint, wiring use case (`UseCaseConfig`), job hết hạn lời mời / task quá hạn (`SchedulingConfig`) |

## Luồng chính

```
Business                                   KOC
────────                                   ───
POST /campaigns                (draft)
PUT  /campaigns/{id}/content-formats|kpis|milestones|requirements
POST /campaigns/{id}/submit    (ready_to_recruit)
POST /campaigns/{id}/invitations ───────►  GET  /invitations/me
                                           POST /invitations/{id}/accept   → workspace + điều khoản v1 (pending)
                                           POST /workspaces/{id}/agreement/confirm  → chính thức tham gia
POST /campaigns/{id}/activate  (active, cần ≥ 1 KOC đã confirm)
POST /workspaces/{id}/tasks    ─────────►  POST /tasks/{id}/start | submit
POST /tasks/{id}/complete | request-revision
POST /workspaces/{id}/messages ◄────────►  POST /workspaces/{id}/messages
POST /campaigns/{id}/budget-changes (chỉ khi active, bắt buộc lý do — BR-1.4)
POST /campaigns/{id}/complete | cancel     → đóng mọi workspace
```

Mọi path có prefix `/api/v1`, và trên k8s thêm context path `/campaign`. Swagger UI: `/swagger-ui.html`.

## Phân quyền

| Ai | Lấy từ JWT | Được làm |
|----|------------|----------|
| Business | `role=business`, `business_profile_id` | Mọi thao tác ghi trên campaign có `business_id` = tenant của mình (BR-8.3) |
| KOC | `role=koc`, `koc_profile_id` | Trả lời lời mời có `koc_id` của mình, xác nhận điều khoản, làm task (sau khi confirm) |
| Admin / Moderator | `role` | Chỉ xem (xử lý tranh chấp — FC7) |

`koc_profile_id` do identity-service gắn (`PUT /identity/api/v1/users/{id}/koc-profile`).

## Biến môi trường

| Biến | Mặc định | Ghi chú |
|------|----------|---------|
| `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` | local | k8s: Secret `db-credentials` do `terraform-platform` tạo |
| `LIQUIBASE_ENABLED` | **`false`** | k8s giữ `false` — schema do Job `database-migration` chạy (`changelog/campaign/`). Local set `true` để chạy bản sao trong `infra/src/main/resources/db/changelog/` |
| `JWT_JWK_SET_URI` | `http://localhost:8081/identity/.well-known/jwks.json` | k8s: URL nội bộ của identity-service |
| `JWT_ISSUER` | `identity-service` | Phải trùng `JWT_ISSUER` của identity-service |
| `CAMPAIGN_JOBS_ENABLED` / `CAMPAIGN_JOBS_INTERVAL` | `true` / `PT1M` | Job hết hạn lời mời (BR-2.2) + gắn cờ task quá hạn (BR-5.3) |

## Build & chạy

```bash
./gradlew build
LIQUIBASE_ENABLED=true DB_URL=jdbc:postgresql://localhost:5432/campaign_dev ./gradlew :apps:bootRun
```

Sửa schema: sửa ở `database-migration/changelog/campaign/` trước, rồi copy sang `infra/src/main/resources/db/changelog/`.
Changeset có precondition `not tableExists` nên service và Job chạy trùng trên cùng DB vẫn an toàn (`MARK_RAN`).

## Ghi chú thiết kế

- 4 cột base `created_at/created_by/updated_at/updated_by` trên mọi bảng; `*_by` = `sub` của JWT, `null` = job hệ thống.
  `campaign_budget_changes` dùng luôn `created_by/created_at` làm "ai đổi / lúc nào".
- Accept lời mời khoá row campaign (`SELECT ... FOR UPDATE`) rồi mới đếm slot — 2 KOC accept cùng lúc không vượt
  `required_koc_qty`. Unique index `uk_invitations_open_campaign_koc` chặn mời trùng.
- Điều khoản: mỗi workspace chỉ 1 bản pending/confirmed (unique index); đổi điều khoản → bản cũ `superseded`.
- **Chưa làm:** kiểm tra Business đã được Admin duyệt (`business_profiles.review_status` — chờ business-service),
  kiểm tra KOC đủ điều kiện nhận lời mời (BR-0.1 — chờ koc-service), notification, audit log.
