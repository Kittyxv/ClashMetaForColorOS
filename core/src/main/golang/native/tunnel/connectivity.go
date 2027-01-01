package tunnel

import (
	"context"
	"sync"
	"time"

	"github.com/metacubex/mihomo/adapter/outboundgroup"
	C "github.com/metacubex/mihomo/constant"
	"github.com/metacubex/mihomo/constant/provider"
	"github.com/metacubex/mihomo/log"
	"github.com/metacubex/mihomo/tunnel"
)

func HealthCheck(name string) {
	p := tunnel.Proxies()[name]

	if p == nil {
		log.Warnln("Request health check for `%s`: not found", name)

		return
	}

	g, ok := p.Adapter().(outboundgroup.ProxyGroup)
	if !ok {
		log.Warnln("Request health check for `%s`: invalid type %s", name, p.Type().String())

		return
	}

	wg := &sync.WaitGroup{}

	for _, pr := range g.Providers() {
		wg.Add(1)

		go func(provider provider.ProxyProvider) {
			provider.HealthCheck()

			wg.Done()
		}(pr)
	}

	wg.Wait()
}

func HealthCheckAll() {
	for _, g := range QueryProxyGroupNames(false) {
		go func(group string) {
			HealthCheck(group)
		}(g)
	}
}

// ProxyDelay 对单个节点做一次 URL 测速，结果写入该节点的延迟历史（分组查询即可读到），
// 返回毫秒延迟；节点不存在、失败或超时返回 -1。与 group 的 healthCheck 不同，
// 调用方可以并发跑多个 ProxyDelay 并逐个拿到结果，实现「秒测速」的渐进式刷新。
func ProxyDelay(name, url string, timeoutMs int) int {
	p := tunnel.Proxies()[name]
	if p == nil {
		return -1
	}

	if url == "" {
		url = C.DefaultTestURL
	}
	if timeoutMs <= 0 {
		timeoutMs = 2000
	}

	ctx, cancel := context.WithTimeout(context.Background(), time.Duration(timeoutMs)*time.Millisecond)
	defer cancel()

	delay, err := p.URLTest(ctx, url, nil)
	if err != nil || delay == 0 {
		return -1
	}

	return int(delay)
}
