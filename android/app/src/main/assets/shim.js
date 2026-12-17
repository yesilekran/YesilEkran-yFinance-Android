/* YeşilEkran-yFinance — Android WebView uyum katmanı: blob/data "indir" bağlantılarını Android paylaşım menüsüne yönlendirir */
(function () {
  if (window.__pcShim) return;
  window.__pcShim = true;
  var B = window.AndroidBridge;
  if (!B) return;
  var orig = HTMLAnchorElement.prototype.click;
  HTMLAnchorElement.prototype.click = function () {
    var href = this.href || '';
    if (this.hasAttribute('download') && /^(blob:|data:)/.test(href)) {
      var name = this.getAttribute('download') || 'dosya';
      fetch(href).then(function (r) { return r.blob(); }).then(function (blob) {
        var fr = new FileReader();
        fr.onload = function () { B.saveFile(name, String(fr.result).split(',')[1] || '', blob.type || 'application/octet-stream'); };
        fr.readAsDataURL(blob);
      });
      return;
    }
    return orig.apply(this, arguments);
  };
})();
