"use strict";

const $ = (selector) => document.querySelector(selector);
const shopList = $("#shops");
const loginDialog = $("#login-dialog");
const loginForm = $("#login");
const updateForm = $("#update-shop");
const voucherForm = $("#publish-voucher");
const state = { session: null, category: "", keyword: "", page: 0, shopId: null, orderId: null };

let listVersion = 0;
let detailVersion = 0;
let orderVersion = 0;

async function api(path, options = {}) {
    const { method = "GET", payload } = options;
    const headers = { Accept: "application/json" };
    let body;
    if (method !== "GET") {
        headers[state.session.csrfHeader] = state.session.csrfToken;
    }
    if (payload instanceof URLSearchParams) {
        body = payload;
    } else if (payload !== undefined) {
        headers["Content-Type"] = "application/json";
        body = JSON.stringify(payload);
    }
    const response = await fetch(path, { method, headers, body, cache: "no-store" });
    if (!response.ok) {
        const problem = await response.json().catch(() => ({}));
        const messages = { 400: "请检查输入内容。", 401: "请检查账号和密码，或重新登录。", 403: "当前会话或账号没有此操作权限。", 404: "该记录不存在。" };
        throw new Error(problem.detail || messages[response.status] || "服务暂时不可用，请重试。");
    }
    if (response.status !== 204) return response.json();
}

function notify(message, isError = false) {
    const notice = $("#notice");
    notice.textContent = message;
    notice.classList.toggle("error", isError);
    notice.hidden = !message;
}

async function refreshSession() {
    state.session = await api("/api/session");
    const account = state.session.account;
    const signedInAs = $("#signed-in-as");
    signedInAs.textContent = account?.displayName || "";
    signedInAs.hidden = !account;
    $("#logout").hidden = !account;
    $("#open-login").hidden = Boolean(account);
    restoreOrder();
}

function element(tag, text, className) {
    const node = document.createElement(tag);
    node.textContent = text;
    if (className) node.className = className;
    return node;
}

function markSelectedShop() {
    for (const card of shopList.querySelectorAll(".shop-card")) {
        card.setAttribute("aria-current", String(Number(card.dataset.id) === state.shopId));
    }
}

async function loadShops({ showFirst = true } = {}) {
    const request = ++listVersion;
    const query = new URLSearchParams({ keyword: state.keyword, category: state.category, page: state.page });
    const data = await api("/api/shops?" + query);
    if (request !== listVersion) return;
    shopList.replaceChildren();
    for (const shop of data.items) {
        const card = element("button", "", "shop-card");
        card.type = "button";
        card.dataset.id = shop.id;
        card.append(element("strong", shop.name), element("small", shop.category + " · " + shop.address));
        card.addEventListener("click", () => run(() => selectShop(shop.id, { focus: true })));
        shopList.append(card);
    }
    if (!data.items.length) {
        shopList.append(element("p", "没有找到符合条件的商家。", "muted"));
    }
    $("#previous").disabled = data.page === 0;
    $("#next").disabled = !data.hasNext;
    $("#pagination").hidden = data.page === 0 && !data.hasNext;
    markSelectedShop();
    if (showFirst && !data.items.some((shop) => shop.id === state.shopId)) {
        await selectShop(data.items[0]?.id ?? null);
    }
}

function renderVoucher(voucher) {
    const money = new Intl.NumberFormat("zh-CN", { maximumFractionDigits: 2 });
    const date = new Intl.DateTimeFormat("zh-CN", { dateStyle: "medium", timeStyle: "short" });
    const availability = Date.parse(voucher.startsAt) > Date.now() ? "待生效" : "剩余 " + voucher.stock + " 张";
    const card = element("div", "", "voucher");
    card.append(
        element("strong", voucher.title),
        element("span", "立减 ¥" + money.format(voucher.discountCents / 100)),
        element("small", "满 ¥" + money.format(voucher.minimumSpendCents / 100) + " 可用 · " + availability),
        element("small", date.format(new Date(voucher.startsAt)) + " 至 " + date.format(new Date(voucher.endsAt)))
    );
    if (state.session?.seckillEnabled) {
        const disabled = voucher.stock <= 0;
        const label = disabled ? "已抢完" : state.session.account ? "立即抢券" : "登录后抢券";
        const button = element("button", label, "quiet-button seckill-button");
        button.type = "button";
        button.disabled = disabled;
        button.addEventListener("click", () => startOrder(voucher.id, button));
        card.append(button);
    }
    return card;
}

function orderStorageKey() {
    return "yajian.latest-order." + state.session.account.username;
}

function restoreOrder() {
    ++orderVersion;
    state.orderId = null;
    $("#order-tracker").hidden = true;
    if (!state.session.seckillEnabled || !state.session.account) return;
    const previous = sessionStorage.getItem(orderStorageKey());
    if (previous) {
        showOrder({ orderId: previous, status: "PENDING" });
        pollOrder().catch((error) => { $("#order-status").textContent = error.message; });
    }
}

function showOrder(order) {
    const reasons = {
        ALREADY_ORDERED: "该优惠券已下过一单",
        STOCK_EXHAUSTED: "优惠券库存已抢完",
        OUTSIDE_WINDOW: "下单时间不在活动有效期内"
    };
    const messages = {
        PENDING: "已提交，等待生成订单",
        CREATED: "下单成功",
        REJECTED: "下单失败 · " + (reasons[order.reason] || "请查看活动状态")
    };
    state.orderId = order.orderId;
    $("#order-id").textContent = order.orderId;
    $("#order-status").textContent = messages[order.status];
    $("#order-tracker").hidden = false;
}

async function pollOrder() {
    const id = state.orderId;
    const version = ++orderVersion;
    for (let attempt = 0; attempt < 20; attempt += 1) {
        if (version !== orderVersion) return;
        let order;
        try {
            order = await api("/api/orders/" + encodeURIComponent(id));
        } catch (error) {
            if (version !== orderVersion) return;
            throw error;
        }
        if (version !== orderVersion) return;
        showOrder(order);
        if (order.status !== "PENDING") {
            if (order.status === "CREATED" && state.shopId !== null) await selectShop(state.shopId);
            return;
        }
        await new Promise((resolve) => setTimeout(resolve, 1000));
    }
    if (version === orderVersion) $("#order-status").textContent = "订单仍在处理，可以稍后刷新";
}

async function startOrder(voucherId, button) {
    if (!state.session.account) {
        setFormError(loginForm, "");
        loginDialog.showModal();
        return;
    }
    const account = state.session.account.username;
    button.disabled = true;
    try {
        const order = await api("/api/vouchers/" + voucherId + "/seckill", { method: "POST" });
        if (state.session?.account?.username !== account) return;
        sessionStorage.setItem(orderStorageKey(), order.orderId);
        showOrder(order);
        $("#order-tracker").scrollIntoView({ block: "nearest" });
        if (order.status === "PENDING") await pollOrder();
    } catch (error) {
        notify(error.message, true);
    } finally {
        button.disabled = false;
    }
}

async function selectShop(id, { focus = false } = {}) {
    const request = ++detailVersion;
    if (id === null) {
        state.shopId = null;
        $("#shop-detail").hidden = true;
        $("#empty-detail").hidden = false;
        markSelectedShop();
        return;
    }
    const { shop, vouchers, canManage } = await api("/api/shops/" + id);
    if (request !== detailVersion) return;
    if (state.shopId !== shop.id) {
        voucherForm.reset();
        $("#update-panel").open = false;
        $("#voucher-panel").open = false;
        setFormError(updateForm, "");
        setFormError(voucherForm, "");
    }
    state.shopId = shop.id;
    for (const [field, value] of Object.entries({
        category: shop.category, name: shop.name, description: shop.description, address: shop.address, hours: shop.businessHours
    })) {
        $("#detail-" + field).textContent = value;
    }
    const voucherList = $("#vouchers");
    voucherList.replaceChildren(...vouchers.map(renderVoucher));
    if (!vouchers.length) voucherList.append(element("p", "暂无优惠券。", "muted"));
    $("#merchant-tools").hidden = !canManage;
    if (canManage) {
        for (const formField of ["name", "category", "address", "businessHours", "description"]) {
            updateForm.elements.namedItem(formField).value = shop[formField];
        }
    }
    $("#empty-detail").hidden = true;
    $("#shop-detail").hidden = false;
    markSelectedShop();
    if (focus) $("#detail-name").focus();
}

function setFormError(form, message) {
    const error = form.querySelector(".form-error");
    error.textContent = message;
    error.hidden = !message;
}

async function withForm(event, action) {
    event.preventDefault();
    const form = event.currentTarget;
    const button = form.querySelector("button[type=submit]");
    if (button.disabled) return;
    button.disabled = true;
    setFormError(form, "");
    try {
        await action(new FormData(form));
    } catch (error) {
        setFormError(form, error.message);
    } finally {
        button.disabled = false;
    }
}

async function run(action) {
    try {
        await action();
    } catch (error) {
        notify(error.message, true);
    }
}

function setLocalDate(input, value) {
    const local = new Date(value.getTime() - value.getTimezoneOffset() * 60_000);
    input.value = local.toISOString().slice(0, 16);
}

$("#search").addEventListener("submit", (event) => {
    event.preventDefault();
    state.keyword = $("#keyword").value.trim();
    state.page = 0;
    run(loadShops);
});

$("#filters").addEventListener("click", (event) => {
    const button = event.target.closest("button[data-category]");
    if (!button) return;
    state.category = button.dataset.category;
    state.page = 0;
    for (const filter of $("#filters").querySelectorAll("button")) {
        filter.setAttribute("aria-pressed", String(filter === button));
    }
    run(loadShops);
});

for (const [name, direction] of [["previous", -1], ["next", 1]]) {
    $("#" + name).addEventListener("click", () => {
        state.page += direction;
        run(loadShops);
    });
}

$("#open-login").addEventListener("click", () => {
    setFormError(loginForm, "");
    loginDialog.showModal();
});
$("#close-login").addEventListener("click", () => loginDialog.close());
$("#refresh-order").addEventListener("click", () => run(pollOrder));
loginForm.addEventListener("submit", (event) => withForm(event, async (data) => {
    if (!state.session) await refreshSession();
    await api("/api/session", { method: "POST", payload: new URLSearchParams(data) });
    await refreshSession();
    loginDialog.close();
    loginForm.reset();
    if (state.shopId !== null) await selectShop(state.shopId);
    notify("已登录。");
}));

$("#logout").addEventListener("click", () => run(async () => {
    await api("/api/session/logout", { method: "POST" });
    await refreshSession();
    $("#merchant-tools").hidden = true;
    if (state.shopId !== null) await selectShop(state.shopId);
    notify("已退出。");
}));

updateForm.addEventListener("submit", (event) => withForm(event, async (data) => {
    const shopId = state.shopId;
    await api("/api/merchant/shops/" + shopId, { method: "PUT", payload: Object.fromEntries(data) });
    if (state.shopId === shopId) {
        $("#update-panel").open = false;
        await selectShop(shopId);
    }
    await loadShops({ showFirst: false });
    notify("店铺信息已保存。");
}));

$("#voucher-panel").addEventListener("toggle", (event) => {
    if (!event.currentTarget.open || voucherForm.elements.namedItem("startsAt").value) return;
    const now = new Date();
    setLocalDate(voucherForm.elements.namedItem("startsAt"), now);
    setLocalDate(voucherForm.elements.namedItem("endsAt"), new Date(now.getTime() + 7 * 86_400_000));
});

voucherForm.addEventListener("submit", (event) => withForm(event, async (data) => {
    const shopId = state.shopId;
    const payload = {
        title: data.get("title"),
        minimumSpendCents: Math.round(Number(data.get("minimum")) * 100),
        discountCents: Math.round(Number(data.get("discount")) * 100),
        stock: Number(data.get("stock")),
        startsAt: new Date(data.get("startsAt")).toISOString(),
        endsAt: new Date(data.get("endsAt")).toISOString()
    };
    await api("/api/merchant/shops/" + shopId + "/vouchers", { method: "POST", payload });
    if (state.shopId === shopId) {
        voucherForm.reset();
        $("#voucher-panel").open = false;
        await selectShop(shopId);
    }
    notify("优惠券已发布。");
}));

run(async () => {
    await loadShops();
    await refreshSession();
    if ((state.session.account || state.session.seckillEnabled) && state.shopId !== null) await selectShop(state.shopId);
});
