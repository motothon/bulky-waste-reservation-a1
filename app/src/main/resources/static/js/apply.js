// 申込の画面: 町名を選んだら収集日を出し直す。品目と個数を選ぶたびに合計を出す（金額は送ったあとサーバーが計算し直す）。
document.addEventListener('DOMContentLoaded', () => {
  const town = document.getElementById('townId');
  if (town) {
    town.addEventListener('change', () => {
      const url = new URL(window.location.href);
      url.searchParams.set('townId', town.value);
      window.location.href = url.toString();
    });
  }
  const inputs = Array.from(document.querySelectorAll('input[data-fee]'));
  const total = document.getElementById('total');
  const count = document.getElementById('count');
  const update = () => {
    let yen = 0;
    let n = 0;
    inputs.forEach((i) => {
      const q = parseInt(i.value || '0', 10);
      if (q > 0) {
        yen += q * parseInt(i.dataset.fee, 10);
        n += q;
      }
    });
    if (total) total.textContent = yen.toLocaleString('ja-JP');
    if (count) count.textContent = String(n);
  };
  inputs.forEach((i) => i.addEventListener('input', update));
  update();
});
