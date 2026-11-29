// Reconhecimento facial no navegador (face-api). Só o "descritor" (128 números) vai ao servidor;
// a comparação e a identificação são feitas no servidor.
window.Face = (function () {
  var pronto = null;
  function carregar() {
    if (pronto) return pronto;
    pronto = new Promise(function (ok, erro) {
      var s = document.createElement('script');
      s.src = '/vendor/face-api.js'; s.onload = ok; s.onerror = function () { erro(new Error('Não foi possível carregar o reconhecimento facial.')); };
      document.head.appendChild(s);
    }).then(function () {
      var u = '/vendor/model';
      return Promise.all([
        faceapi.nets.tinyFaceDetector.loadFromUri(u),
        faceapi.nets.faceLandmark68TinyNet.loadFromUri(u),
        faceapi.nets.faceRecognitionNet.loadFromUri(u),
      ]);
    });
    return pronto;
  }
  function camera(video) {
    if (!navigator.mediaDevices || !navigator.mediaDevices.getUserMedia)
      return Promise.reject(new Error('Câmera indisponível. Abra pelo endereço https:// (veja o README).'));
    return navigator.mediaDevices.getUserMedia({ video: { facingMode: 'user', width: { ideal: 640 }, height: { ideal: 480 } }, audio: false })
      .then(function (st) { video.srcObject = st; video.setAttribute('playsinline', ''); video.muted = true; return video.play(); });
  }
  // Retorna { descritor, tamanho } (tamanho = largura do rosto / largura da imagem) ou null
  function ler(video) {
    var opt = new faceapi.TinyFaceDetectorOptions({ inputSize: 320, scoreThreshold: 0.6 });
    return faceapi.detectSingleFace(video, opt).withFaceLandmarks(true).withFaceDescriptor().then(function (r) {
      if (!r) return null;
      return { descritor: Array.from(r.descriptor), tamanho: r.detection.box.width / video.videoWidth };
    });
  }
  function foto(video, largura) {
    largura = largura || 320;
    var c = document.createElement('canvas');
    c.width = largura; c.height = Math.round(largura * video.videoHeight / video.videoWidth);
    c.getContext('2d').drawImage(video, 0, 0, c.width, c.height);
    return c.toDataURL('image/jpeg', 0.7);
  }
  return { carregar: carregar, camera: camera, ler: ler, foto: foto };
})();
