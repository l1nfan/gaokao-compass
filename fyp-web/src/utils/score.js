// 与后端 ScoreLimits 的省份规则一致。跨省检索可包含海南的高分段。
export function maxScoreFor(province) {
  return province === '海南' ? 900 : 750
}
