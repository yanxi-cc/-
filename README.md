# 雅鉴生活志

雅鉴生活志是一款本地生活服务练习项目。游客可以浏览商家与优惠，登录用户可以抢券并查看下单结果，店主可以维护店铺并发布优惠券。商家详情使用 Caffeine 和 Redis，Kafka 用于跨实例缓存同步和异步落单。

## 启动

用 **JDK 21** 即可启动演示。Maven Wrapper 首次运行需要网络以下载 Maven 和依赖。

```sh
./mvnw spring-boot:run
```

用浏览器打开 [http://127.0.0.1:8080](http://127.0.0.1:8080)。Windows 可改用 `mvnw.cmd`。默认 `demo` 配置使用内存 H2、Caffeine 和应用会话，重启后会还原演示数据。

需要保留数据或体验完整缓存与秒杀链路时，用下面的命令启动 Docker Compose。

```sh
docker compose up --build
```

Compose 在同一个地址提供应用。MySQL 8.4 保存业务数据、订单和待发布的缓存失效事件，Redis 7.4 保存共享缓存、会话、秒杀库存和待投递记录，Kafka 3.9 传递失效与下单事件。Flyway 自动创建表并加载演示数据。中间件端口只在 Compose 网络内开放，Web 端口只绑定到本机。可以用 `docker compose --profile cache-demo down` 停掉服务，数据卷会保留。

## 演示路径

| 账号 | 密码 | 权限 |
| --- | --- | --- |
| `visitor` | `yajian-demo` | 浏览店铺和优惠券、抢券和查询本人订单 |
| `merchant` | `yajian-demo` | 管理林间咖啡和枝上茶室 |
| `bookshop` | `yajian-demo` | 管理纸间书舍和小满食堂 |

1. 游客搜索「梧桐」，打开林间咖啡，看地址、营业时间和优惠券。
2. 用 `merchant` 登录，打开林间咖啡的「编辑店铺信息」，保存后从店铺详情确认变化。
3. 在「发布优惠券」填写消费门槛、立减金额、发行量和有效期。发布后在「到店优惠」查看结果。
4. 打开纸间书舍确认商家管理面板不可用。退出后用 `visitor` 登录，确认仍能浏览新发布的券。
5. 在 Compose 环境用 `visitor` 打开林间咖啡，点击已生效优惠券的「立即抢券」。在「最近秒杀订单」查看订单号和处理结果。

## HTTP 接口

| 方法与路径 | 用途 |
| --- | --- |
| `GET /api/shops?keyword=&category=&page=0` | 按商家名、地址和类别筛选，按页列出商家 |
| `GET /api/shops/{id}` | 查店铺详情和未过期券，返回当前账号能否管理此店 |
| `GET /api/session` | 查询当前账号和 CSRF 请求头 |
| `POST /api/session` | 使用 `username`、`password` 表单字段登录 |
| `POST /api/session/logout` | 退出会话 |
| `PUT /api/merchant/shops/{id}` | 店主更新店铺信息 |
| `POST /api/merchant/shops/{id}/vouchers` | 店主发布优惠券 |
| `POST /api/vouchers/{id}/seckill` | 登录后参加秒杀。新受理的请求返回 `202`、订单号与查询地址 |
| `GET /api/orders/{orderId}` | 查询本人订单是否处理中、已创建或被拒绝 |

写入请求需要保留会话 Cookie，并带上从 `GET /api/session` 取得的 CSRF 请求头。登录或退出后需要重新取令牌。优惠金额和门槛使用整数分，活动时间使用带时区的 ISO 8601 字符串。数据库记录 UTC 时间，浏览器显示用户本地时间。同一家店、同一名称、同一开始时间的券活动由数据库唯一约束阻止重复发布。

```sh
curl -sS --get --data-urlencode 'keyword=梧桐' http://127.0.0.1:8080/api/shops
curl -sS http://127.0.0.1:8080/api/shops/1
./mvnw test
```

测试通过真实 HTTP 请求检查基础业务与缓存，另有数据库测试覆盖重复事件、一人一单、库存为零和活动时间。页面和 API 由同一个 Spring Boot 服务提供。认证使用 Spring Security，持久层使用 Spring JDBC 和 Flyway。

## 商家详情缓存及同步

- 查询先查 Caffeine。未命中时，布隆过滤器对启动时已分配的 ID 排除确定不存在的记录，再依次查 Redis 和 MySQL。高于启动快照最大值的 ID 会继续查询，以支持新增的自增 ID。不存在的查询结果也会缓存。
- Caffeine 默认最多保留一万条，写入后 15 秒到期。Redis 正常数据保留 5 分钟并加 0 至 60 秒偏移，空值保留 30 秒。缓存仅包含商户资料，优惠券列表和账号权限仍按请求单独查询。
- 修改商家资料时，MySQL 在同一个事务中递增店铺版本并写入待发记录。提交后立即清缓存，后台在收到 Kafka 确认后才删除待发记录。各实例使用独立消费组接收事件，Redis 操作报错时会重试。集群中手动指定 `YAJIAN_INSTANCE_ID` 时，每个实例使用不同的值。
- Redis Lua 按版本清理缓存，并拒绝版本落后的回填。重复或乱序通知只会清理比已知版本旧的缓存。同步完成前存在短暂的旧值窗口，Redis 和 Caffeine 的 TTL 为过期数据提供兜底。

用两实例模式验证同步。

```sh
docker compose --profile cache-demo up --build
```

先在 [实例 B](http://127.0.0.1:8081) 查看林间咖啡，接着在 [实例 A](http://127.0.0.1:8080) 用店主账号修改营业时间。刷新实例 B 后即可验证变化。使用店主会话可以读取 `/actuator/metrics/yajian.shop.cache.lookups?tag=source:caffeine`。把 `caffeine` 替换为 `redis`、`database`、`bloom` 或 `redis_error` 查看其他计数。

## 优惠券秒杀下单

1. Redis Lua 使用 Redis 时间校验活动窗口，检查当期库存和用户的既有订单号。通过后在同一脚本预扣库存、记录用户订单号，并将事件写入 Redis Stream。重复提交会返回同一订单。
2. 后台转发 Stream 事件。Kafka 确认接收后才确认并删除 Stream 记录。发送失败会保留待确认记录，另一个实例可以认领离线转发进程留下的消息。
3. Kafka 消费端在 MySQL 事务内检查订单号及用户是否已下单，执行条件扣库存并创建订单。数据库唯一约束限制同一用户对同一券只能成功下一单。事务提交后才清理 Redis 处理中标记并确认 Kafka 消费。
4. 订单查询优先读取 MySQL 的最终结果。已受理但还在队列中的请求返回 `PENDING`，成功返回 `CREATED`，业务拒绝返回 `REJECTED` 和原因。对账发现重复订单时释放多占用的 Redis 库存，MySQL 库存耗尽时将 Redis 预售库存归零。

在独立的本地 Compose 演示环境也可以用 `docker compose pause kafka` 暂停 Kafka，领一张仍有库存的券，再用 `docker compose unpause kafka` 恢复。恢复前订单保留在处理中，恢复后刷新订单即可查看结果。Compose 的 Redis 开启 AOF。抢券后的门店余量显示以 MySQL 已确认库存为准，后台落单期间可能短暂滞后。

## 开发范围

当前已交付基础业务、多级缓存、缓存同步和优惠券秒杀。后续计划实现 LangChain4j 客服与到店预约。演示用账号和数据适用于本机环境。

业务主题参考黑马点评 Redis 实战课程与社区项目，本项目的页面、代码和演示数据独立实现。 [课程](https://www.bilibili.com/video/BV1cr4y1671t) · [社区参考仓库](https://github.com/haopengmai/dianping)
