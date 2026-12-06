"""
缓存击穿（Hotspot Breakdown）并发验证脚本：
1. 登录拿令牌
2. 原样触发一次 update，让 Redis 里的 blog:detail:1 立即失效（模拟热点 key 刚过期的瞬间）
3. 用 Barrier 栅栏让 20 个线程在同一毫秒同时请求 GET /blog/getBlogDetail?blogId=1
4. 观察 blog-info-service 控制台：
   - 只会打印 1 次「缓存未命中，回源查询数据库重建缓存」及 1 条 SELECT SQL
   - 其余 19 个并发请求全部命中「Double-Check 命中缓存」或一重缓存！
"""
import json
import threading
import time
import urllib.request
from concurrent.futures import ThreadPoolExecutor, as_completed

BASE = 'http://127.0.0.1:18080'
OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))
CONCURRENCY = 20
TARGET_BLOG_ID = 1


def call(method, path, body=None, token=None):
    data = json.dumps(body).encode('utf-8') if body is not None else None
    req = urllib.request.Request(BASE + path, data=data, method=method)
    if body is not None:
        req.add_header('Content-Type', 'application/json')
    if token:
        req.add_header('user_token', token)
    with OPENER.open(req, timeout=15) as resp:
        raw = resp.read().decode('utf-8')
        return resp.status, json.loads(raw)


def main():
    print('=== [1] 登录获取测试令牌 ===')
    _, login_res = call('POST', '/user/login', {'userName': 'zhangsan', 'password': '123456'})
    token = login_res['data']['token']
    print('  登录成功, userId=%s' % login_res['data']['userId'])

    print('\n=== [2] 淘汰热点缓存 blog:detail:%d（模拟热点 key 刚好过期） ===' % TARGET_BLOG_ID)
    _, detail_res = call('GET', '/blog/getBlogDetail?blogId=%d' % TARGET_BLOG_ID, token=token)
    blog = detail_res['data']
    call('POST', '/blog/update', {
        'id': TARGET_BLOG_ID,
        'title': blog['title'],
        'content': blog['content']
    }, token=token)
    print('  缓存已清空，准备在控制台观察 SQL 次数...')

    print('\n=== [3] 启动 %d 个并发线程同一毫秒齐射 getBlogDetail(blogId=%d) ===' % (CONCURRENCY, TARGET_BLOG_ID))
    barrier = threading.Barrier(CONCURRENCY)

    def worker(idx):
        barrier.wait()  # 所有线程在此对齐，同时放行
        t0 = time.perf_counter()
        status, res = call('GET', '/blog/getBlogDetail?blogId=%d' % TARGET_BLOG_ID, token=token)
        cost_ms = (time.perf_counter() - t0) * 1000
        return idx, status, res.get('code'), cost_ms

    start = time.perf_counter()
    ok_count = 0
    with ThreadPoolExecutor(max_workers=CONCURRENCY) as pool:
        futures = [pool.submit(worker, i) for i in range(CONCURRENCY)]
        for f in as_completed(futures):
            idx, status, code, cost_ms = f.result()
            if status == 200 and code == 200:
                ok_count += 1

    total_ms = (time.perf_counter() - start) * 1000
    print('  并发结果: %d/%d 成功，总耗时 %.1f ms' % (ok_count, CONCURRENCY, total_ms))
    print('\n👉 现在去看 blog-info-service 的 IDEA 控制台日志：')
    print('   预期只有 1 条 "缓存未命中，回源查询数据库重建缓存"（只打 1 次 MySQL），')
    print('   其余请求全部打印 "Double-Check 命中缓存（避免重复回源）" 或 "博客详情命中缓存"！')


if __name__ == '__main__':
    main()
