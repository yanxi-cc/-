# 雅鉴生活志

雅鉴生活志是一款本地生活服务练习项目。当前可以浏览和搜索商家、查看店铺与优惠、登录演示账号，以及用商家账号维护自己的店铺和发布优惠券。

## 启动

用 **JDK 21** 即可启动演示。Maven Wrapper 首次运行需要网络以下载 Maven 和依赖。

```sh
./mvnw spring-boot:run
```

用浏览器打开 [http://127.0.0.1:8080](http://127.0.0.1:8080)。Windows 可改用 `mvnw.cmd`。默认 `demo` 配置使用内存 H2 和应用会话，重启后会还原演示数据。

需要保留数据或验证 MySQL、Redis 时，用下面的命令启动 Docker Compose。

```sh
docker compose up --build
```

Compose 在同一个地址提供应用。MySQL 8.4 保存业务数据，Redis 7.4 保存 Web 会话。Flyway 自动创建表并加载演示数据。MySQL 和 Redis 端口只在 Compose 网络内开放，Web 端口只绑定到本机。可以用 `docker compose down` 停掉服务，数据卷会保留。

## 演示路径

| 账号 | 密码 | 权限 |
| --- | --- | --- |
| `visitor` | `yajian-demo` | 浏览店铺和优惠券 |
| `merchant` | `yajian-demo` | 管理林间咖啡和枝上茶室 |
| `bookshop` | `yajian-demo` | 管理纸间书舍和小满食堂 |

1. 游客搜索「梧桐」，打开林间咖啡，看地址、营业时间和优惠券。
2. 用 `merchant` 登录，打开林间咖啡的「编辑店铺信息」，保存后从店铺详情确认变化。
3. 在「发布优惠券」填写消费门槛、立减金额、发行量和有效期。发布后在「到店优惠」查看结果。
4. 打开纸间书舍确认商家管理面板不可用。退出后用 `visitor` 登录，确认仍能浏览新发布的券。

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

写入请求需要保留会话 Cookie，并带上从 `GET /api/session` 取得的 CSRF 请求头。登录或退出后需要重新取令牌。优惠金额和门槛使用整数分，活动时间使用带时区的 ISO 8601 字符串。数据库记录 UTC 时间，浏览器显示用户本地时间。同一家店、同一名称、同一开始时间的券活动由数据库唯一约束阻止重复发布。

```sh
curl -sS --get --data-urlencode 'keyword=梧桐' http://127.0.0.1:8080/api/shops
curl -sS http://127.0.0.1:8080/api/shops/1
./mvnw test
```

测试通过真实 HTTP 请求验证查询、登录和退出、跨店授权、输入校验和优惠券重复发布。页面和 API 由同一个 Spring Boot 服务提供。认证使用 Spring Security，持久层使用 Spring JDBC 和 Flyway。

## 开发范围

当前交付的是基础业务，包括优惠券的发布与展示。后续计划实现 Caffeine 与 Redis 多级缓存、Kafka 缓存失效和秒杀落单，以及 LangChain4j 客服与到店预约。演示用账号和数据适用于本机环境。

业务主题参考黑马点评 Redis 实战课程与社区项目，本项目的页面、代码和演示数据独立实现。 [课程](https://www.bilibili.com/video/BV1cr4y1671t) · [社区参考仓库](https://github.com/haopengmai/dianping)
