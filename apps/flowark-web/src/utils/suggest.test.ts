import { describe, expect, it } from 'vitest';
import { parsePairs, suggestAttributes } from './suggest';

describe('parsePairs', () => {
  it('shouldReadQuotedAndUnquotedPairs', () => {
    const pairs = parsePairs('index=abc kubernetes.cluster="abcvd" env=\'prod\' correlationId=corr-1');
    expect(pairs).toEqual([
      { name: 'index', value: 'abc' },
      { name: 'kubernetes.cluster', value: 'abcvd' },
      { name: 'env', value: 'prod' },
      { name: 'correlationId', value: 'corr-1' },
    ]);
  });

  it('shouldKeepTheFirstValueOfARepeatedName', () => {
    expect(parsePairs('a=1 a=2')).toEqual([{ name: 'a', value: '1' }]);
  });

  it('shouldReturnNothingForPlainText', () => {
    expect(parsePairs('Payment request received')).toEqual([]);
  });
});

describe('suggestAttributes', () => {
  const layerOf = (text: string, name: string) => suggestAttributes(text).find((s) => s.name === name)?.layer;

  it('shouldPutIndexAndAppAtTheSystemLayer', () => {
    expect(layerOf('index=abc', 'index')).toBe('system');
    expect(layerOf('appname=payments', 'appname')).toBe('system');
  });

  it('shouldPutClusterAndNamespaceAtThePlatformLayer', () => {
    expect(layerOf('kubernetes.cluster=x', 'kubernetes.cluster')).toBe('platform');
    expect(layerOf('namespace=pay', 'namespace')).toBe('platform');
    expect(layerOf('region=eastus', 'region')).toBe('platform');
  });

  it('shouldPutEnvironmentTagAtTheEnvironmentLayer', () => {
    expect(layerOf('env=prod', 'env')).toBe('environment');
  });

  it('shouldPutIdentifiersAtTheProductLayer', () => {
    expect(layerOf('correlationId=1', 'correlationId')).toBe('product');
    expect(layerOf('paymentId=PAY-1', 'paymentId')).toBe('product');
  });

  it('shouldDefaultUnknownNamesToTheSystemLayer', () => {
    const s = suggestAttributes('zzz=1')[0];
    expect(s.layer).toBe('system');
    expect(s.reason).toMatch(/not recognised/);
  });
});
