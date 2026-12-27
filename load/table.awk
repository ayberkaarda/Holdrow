# Median of the rounds for each load and strategy.
function value(name) { match($0, "\"" name "\":[^,}]*"); return substr($0, RSTART + length(name) + 3, RLENGTH - length(name) - 3) }
function median(key, name,   n, i, j, t, v) {
  n = rounds[key]
  for (i = 1; i <= n; i++) v[i] = seen[key, name, i] + 0
  for (i = 2; i <= n; i++) for (j = i; j > 1 && v[j - 1] > v[j]; j--) { t = v[j]; v[j] = v[j - 1]; v[j - 1] = t }
  return n % 2 ? v[(n + 1) / 2] : (v[n / 2] + v[n / 2 + 1]) / 2
}
{
  strategy = value("strategy"); load = value("load"); gsub("\"", "", strategy); gsub("\"", "", load)
  key = load SUBSEP strategy; n = ++rounds[key]
  split("perSecond heldPerSecond conflicts p50 p95 p99 failed", names, " ")
  for (i in names) seen[key, names[i], n] = value(names[i])
}
END {
  print "| Contention | Strategy | Answers/s | Held/s | Conflicts | p50 | p95 | p99 | Failed |"
  print "| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |"
  split("low high", loads, " "); split("pessimistic optimistic redis", strategies, " ")
  for (l = 1; l <= 2; l++) for (s = 1; s <= 3; s++) {
    k = loads[l] SUBSEP strategies[s]
    printf "| %s | %s | %d | %d | %.1f %% | %.1f ms | %.1f ms | %.1f ms | %d |\n", loads[l], strategies[s], median(k, "perSecond"), median(k, "heldPerSecond"), median(k, "conflicts"), median(k, "p50"), median(k, "p95"), median(k, "p99"), median(k, "failed")
  }
}
